import sys
import unittest
from datetime import datetime, timezone
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from notify_project_status import DISCORD_LIMIT, format_messages, select_changes  # noqa: E402

SINCE = datetime(2026, 12, 29, 6, 0, tzinfo=timezone.utc)
UNTIL = datetime(2026, 12, 29, 6, 5, tzinfo=timezone.utc)


def issue(number, status, updated_at, title="제목"):
    return {
        "status": {"name": status, "updatedAt": updated_at},
        "content": {"number": number, "title": title, "url": f"https://github.com/o/Fin-BE/issues/{number}",
                    "repository": {"name": "Fin-BE"}},
    }


class SelectChangesTest(unittest.TestCase):
    def test_picks_only_changes_inside_window_in_change_order(self):
        items = [
            issue(1, "검증", "2026-12-29T06:04:00Z"),
            issue(2, "접수", "2026-12-29T05:59:59Z"),  # 지난 구간
            issue(3, "진행 중", "2026-12-29T06:01:00Z"),
            issue(4, "완료", "2026-12-29T06:05:01Z"),  # 다음 구간
        ]
        changes = select_changes(items, SINCE, UNTIL)
        self.assertEqual(["Fin-BE#3", "Fin-BE#1"], [c["ref"] for c in changes])

    def test_window_excludes_since_and_includes_until(self):
        # 연속한 두 실행의 구간이 겹치지도 비지도 않아야 한다.
        items = [issue(1, "접수", "2026-12-29T06:00:00Z"), issue(2, "접수", "2026-12-29T06:05:00Z")]
        self.assertEqual(["Fin-BE#2"], [c["ref"] for c in select_changes(items, SINCE, UNTIL)])

    def test_skips_cards_without_status_and_handles_drafts(self):
        items = [
            {"status": None, "content": {"number": 9, "title": "x", "url": "u", "repository": {"name": "Fin-BE"}}},
            {"status": {"name": "접수", "updatedAt": "2026-12-29T06:02:00Z"}, "content": {"title": "초안 카드"}},
        ]
        changes = select_changes(items, SINCE, UNTIL)
        self.assertEqual([("초안", "초안 카드", None)], [(c["ref"], c["title"], c["url"]) for c in changes])


class FormatMessagesTest(unittest.TestCase):
    def test_one_line_per_card_with_link(self):
        changes = select_changes([issue(80, "진행 중", "2026-12-29T06:01:00Z", "버그")], SINCE, UNTIL)
        self.assertEqual(
            ["**진행 중** [Fin-BE#80](<https://github.com/o/Fin-BE/issues/80>) 버그"],
            format_messages(changes),
        )

    def test_splits_messages_under_discord_limit(self):
        items = [issue(n, "접수", "2026-12-29T06:01:00Z", "가" * 300) for n in range(1, 21)]
        messages = format_messages(select_changes(items, SINCE, UNTIL))
        self.assertGreater(len(messages), 1)
        self.assertTrue(all(len(m) <= DISCORD_LIMIT for m in messages))
        self.assertEqual(20, sum(m.count("**접수**") for m in messages))

    def test_no_changes_no_messages(self):
        self.assertEqual([], format_messages([]))


if __name__ == "__main__":
    unittest.main()
