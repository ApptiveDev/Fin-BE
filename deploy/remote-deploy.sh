#!/usr/bin/env bash
# deploy.yml이 서버에서 실행한다. 표준 입력으로 GHCR 읽기 토큰(GITHUB_TOKEN)을 받는다.
set -euo pipefail
cd "$(dirname "$0")"
chmod 600 .env

sudo docker login ghcr.io -u github-actions --password-stdin
# nginx는 태그가 고정이라 버전을 올린 배포에서만 새로 받는다.
# postgres는 태그(pg16)가 움직여서 받으면 DB가 재시작될 수 있으므로 여기서 받지 않는다.
# prod의 postgres(Cloud SQL Auth Proxy)는 태그가 고정이라, 버전을 올리면 아래 up이 없는 이미지로 보고 받는다.
# 서비스 구성은 .env의 COMPOSE_FILE을 따른다(prod는 docker-compose.prod.yml을 덮어쓴다).
sudo docker compose pull backend nginx
sudo docker logout ghcr.io

sudo docker compose up -d
# backend가 새로 만들어지면 IP가 바뀐다. nginx는 기동 시 backend 주소를 잡으므로 다시 띄운다.
sudo docker compose restart nginx

# .env의 값은 작은따옴표로 감싸여 있다.
env_value() {
  sed -n "s/^$1='\\(.*\\)'$/\\1/p" .env
}

# 표준 입력의 SQL을 앱 DB 계정으로 실행한다.
run_sql() {
  local options=(-q -v ON_ERROR_STOP=1 --single-transaction)
  if [ -n "$(env_value CLOUD_SQL_INSTANCE)" ]; then
    # prod의 postgres 서비스는 Cloud SQL Auth Proxy라 psql이 없다. 접속 정보는 psql 서비스의 환경변수에 있다.
    sudo docker compose run --rm -T --no-deps psql "${options[@]}"
  else
    sudo docker compose exec -T postgres psql "${options[@]}" -U user -d database
  fi
}

# 운영 대시보드(Grafana)용 읽기 전용 DB 계정과 PDC. 값이 등록되지 않은 환경에서는 건너뛴다.
setup_grafana() {
  local password
  password=$(env_value GRAFANA_DB_PASSWORD)
  if [ -n "$password" ]; then
    if [[ ! "$password" =~ ^[A-Za-z0-9]{16,}$ ]]; then
      echo "GRAFANA_DB_PASSWORD must be 16+ alphanumeric characters" >&2
      return 1
    fi
    # 비밀번호가 프로세스 목록에 남지 않게 표준 입력으로 넘긴다.
    {
      cat grafana/reader-grants.sql
      echo "ALTER ROLE grafana_reader LOGIN PASSWORD '$password';"
    } | run_sql || return 1
  fi
  if [ -n "$(env_value GRAFANA_PDC_TOKEN)" ] && [ -n "$(env_value GRAFANA_PDC_CLUSTER)" ] \
      && [ -n "$(env_value GRAFANA_HOSTED_ID)" ]; then
    sudo docker compose --profile grafana up -d --no-deps pdc-agent || return 1
  fi
}

# nginx를 거쳐 공개 API가 응답할 때까지 기다린다(e2-micro에서 기동이 느리다).
for _ in $(seq 1 40); do
  if sudo docker compose exec -T nginx \
      wget -q -O /dev/null --no-check-certificate https://127.0.0.1/api/categories; then
    # 대시보드 설정이 실패해도 서비스 배포는 성공으로 본다. Actions 화면에 경고로 남긴다.
    setup_grafana || echo "::warning::Grafana 설정에 실패했습니다. 대시보드가 갱신되지 않을 수 있습니다."
    # 이미지는 SHA 태그가 붙어 -f(태그 없는 이미지만)로는 안 지워진다. 실행 중인 컨테이너가 쓰는 것만 남긴다.
    sudo docker image prune -af
    exit 0
  fi
  sleep 5
done

echo "health check failed" >&2
sudo docker compose logs --tail 200 backend >&2
exit 1
