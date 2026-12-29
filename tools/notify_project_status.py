"""운영 이슈보드(GitHub Projects)에서 Status가 바뀐 카드를 Discord로 알린다.

보드 카드 이동은 레포 웹훅(이슈 이벤트)으로 오지 않고, Actions 트리거도 없어서 주기적으로 조회한다.
이전 상태를 저장하지 않고, Status 값의 updatedAt이 (since, until] 구간에 든 카드만 고른다.
그래서 한 구간 안에서 두 번 옮긴 카드는 마지막 단계만 알린다.

사용법: python tools/notify_project_status.py --since <ISO 시각> --until <ISO 시각>
환경 변수: PROJECT_TOKEN(보드 읽기 권한 토큰), DISCORD_WEBHOOK_URL
"""

import argparse
import json
import os
import urllib.request
from datetime import datetime

OWNER = "ApptiveDev"
PROJECT_NUMBER = 14
DISCORD_LIMIT = 2000

ITEMS_QUERY = """
query($owner: String!, $number: Int!, $cursor: String) {
  organization(login: $owner) {
    projectV2(number: $number) {
      items(first: 100, after: $cursor) {
        pageInfo { hasNextPage endCursor }
        nodes {
          status: fieldValueByName(name: "Status") {
            ... on ProjectV2ItemFieldSingleSelectValue { name updatedAt }
          }
          content {
            ... on Issue { number title url repository { name } }
            ... on PullRequest { number title url repository { name } }
            ... on DraftIssue { title }
          }
        }
      }
    }
  }
}
"""


def _time(value: str) -> datetime:
    return datetime.fromisoformat(value.replace("Z", "+00:00"))


def select_changes(items: list[dict], since: datetime, until: datetime) -> list[dict]:
    """Status가 (since, until] 사이에 바뀐 카드를 바뀐 순서대로 돌려준다."""
    changes = []
    for item in items:
        status = item.get("status") or {}
        if not status.get("updatedAt"):
            continue  # Status가 비어 있는 카드
        changed_at = _time(status["updatedAt"])
        if not since < changed_at <= until:
            continue
        content = item.get("content") or {}
        number = content.get("number")
        changes.append({
            "changed_at": changed_at,
            "status": status["name"],
            "ref": f"{content['repository']['name']}#{number}" if number else "초안",
            "title": content.get("title", ""),
            "url": content.get("url"),
        })
    return sorted(changes, key=lambda change: change["changed_at"])


def format_messages(changes: list[dict]) -> list[str]:
    """한 줄에 카드 하나씩, Discord 메시지 길이 제한에 맞춰 나눈다."""
    lines = []
    for change in changes:
        ref = f"[{change['ref']}](<{change['url']}>)" if change["url"] else change["ref"]
        lines.append(f"**{change['status']}** {ref} {change['title']}"[:DISCORD_LIMIT])

    messages, current = [], ""
    for line in lines:
        if current and len(current) + 1 + len(line) > DISCORD_LIMIT:
            messages.append(current)
            current = ""
        current = f"{current}\n{line}" if current else line
    if current:
        messages.append(current)
    return messages


def _post_json(url: str, body: dict, headers: dict) -> bytes:
    request = urllib.request.Request(
        url,
        data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json", "User-Agent": "fin-project-status-notify", **headers},
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        return response.read()


def fetch_items(token: str) -> list[dict]:
    items, cursor = [], None
    while True:
        variables = {"owner": OWNER, "number": PROJECT_NUMBER, "cursor": cursor}
        raw = _post_json(
            "https://api.github.com/graphql",
            {"query": ITEMS_QUERY, "variables": variables},
            {"Authorization": f"Bearer {token}"},
        )
        data = json.loads(raw)
        if data.get("errors"):
            raise RuntimeError(f"GitHub GraphQL 오류: {data['errors']}")
        page = data["data"]["organization"]["projectV2"]["items"]
        items.extend(page["nodes"])
        if not page["pageInfo"]["hasNextPage"]:
            return items
        cursor = page["pageInfo"]["endCursor"]


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--since", required=True)
    parser.add_argument("--until", required=True)
    args = parser.parse_args()

    changes = select_changes(fetch_items(os.environ["PROJECT_TOKEN"]), _time(args.since), _time(args.until))
    print(f"{args.since} ~ {args.until}: 바뀐 카드 {len(changes)}개")
    for message in format_messages(changes):
        # 이슈 제목은 누구나 쓸 수 있으므로 @everyone 같은 멘션이 울리지 않게 막는다.
        _post_json(os.environ["DISCORD_WEBHOOK_URL"], {"content": message, "allowed_mentions": {"parse": []}}, {})


if __name__ == "__main__":
    main()
