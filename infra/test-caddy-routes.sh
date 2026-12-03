#!/usr/bin/env bash
# caddy/java-routes 의 경로들을 실제 Caddy 로 매칭해, 아래 표의 요청이 Java/Python 중 기대한 쪽으로 가는지 본다.
# 사용: ./test-caddy-routes.sh            (caddy/java-routes 를 읽는다)
#       ./test-caddy-routes.sh /a /b/*    (인자로 준 경로로 시험 — 탐색용)
# Docker 필요. caddy 이미지는 운영 compose 와 같은 버전을 쓴다.
set -euo pipefail
cd "$(dirname "$0")"
CADDY_IMAGE=$(grep -m1 -oE 'caddy:[0-9][^ "]*' docker-compose.prod.yml || echo caddy:2)
if [ "$#" -gt 0 ]; then ROUTES="$*"; else ROUTES=$(tr -d '\r' <caddy/java-routes | grep -vE '^[[:space:]]*(#|$)' | tr '\n' ' '); fi
M=00000000-0000-4000-8000-000000000001
I=00000000-0000-4000-8000-000000000002
[ -n "${ROUTES// /}" ] || { echo '경로가 없다 — 인자를 주거나 caddy/java-routes 를 채운다' >&2; exit 2; }
# 요청 경로|기대 (java/python)
CASES="
/api/v1/meals|java
/api/v1/meals/|python
/api/v1/meals/calendar|java
/api/v1/meals/$M|java
/api/v1/meals/$M/|python
/api/v1/meals/$M/items|java
/api/v1/meals/$M/items/|python
/api/v1/meals/$M/items/$I|java
/api/v1/meals/$M/items/$I/|python
/api/v1/meals/$M/items/$I/nutrition|java
/api/v1/meals/$M/items/$I/nutrition/|python
/api/v1/meals/$M/confirm|java
/api/v1/meals/$M/confirm/|python
/api/v1/meals/$M/evaluation|java
/api/v1/meals/$M/evaluation/|python
/api/v1/meals/$M/feedback|java
/api/v1/meals/$M/feedback/|python
/api/v1/meals/$M/feedback/suggestions|java
/api/v1/meals/$M/feedback/suggestions/|python
/api/v1/meals/$M/feedback/retry|java
/api/v1/meals/$M/feedback/retry/|python
/api/v1/meals/$M/satiety-checkins|java
/api/v1/meals/$M/satiety-checkins/|python
/api/v1/meals/$M/unrelated|python
/api/v1/meals/$M/$I|python
/api/v1/meals/$M/$I/confirm|python
/api/v1/medications/$M|java
/api/v1/users/me|java
/api/v1/home|java
/api/v1/home/|python
/api/v1/dashboard|java
/api/v1/dashboard/|python
/api/v1/insights/long-term|java
/api/v1/insights/long-term/|python
/api/v1/insights/long-term/refresh|java
/api/v1/insights/long-term/refresh/|python
/api/v1/chat/conversations|java
/api/v1/chat/conversations/|python
/api/v1/chat/conversations/latest|java
/api/v1/chat/conversations/latest/|python
/api/v1/chat/conversations/$M|java
/api/v1/chat/conversations/$M/|python
/api/v1/chat/conversations/$M/messages|java
/api/v1/chat/conversations/$M/messages/|python
/api/v1/chat/conversations/$M/unrelated|python
"
CONF=$(mktemp)
chmod 644 "$CONF"
{
  echo ':80 {'
  echo "  @java path $ROUTES"
  echo '  respond @java "java" 200'
  echo '  respond "python" 200'
  echo '}'
} >"$CONF"
# Git Bash 는 Docker(Windows)에 Windows 경로를 넘겨야 하고 /etc/caddy 인자는 변환하면 안 된다.
MOUNT=$CONF
if command -v cygpath >/dev/null 2>&1; then MOUNT=$(cygpath -w "$CONF"); fi
NAME=caddy-route-test-$$
trap 'docker rm -f "$NAME" >/dev/null 2>&1 || true; rm -f "$CONF"' EXIT
MSYS_NO_PATHCONV=1 docker run -d --rm --name "$NAME" -p 127.0.0.1::80 -v "$MOUNT:/etc/caddy/Caddyfile:ro" "$CADDY_IMAGE" >/dev/null
PORT=$(docker port "$NAME" 80/tcp | head -1 | sed 's/.*://')
for _ in $(seq 30); do curl -s "http://127.0.0.1:$PORT/" >/dev/null && break; sleep 0.3; done
FAIL=0
while IFS='|' read -r path want; do
  [ -z "$path" ] && continue
  got=$(curl -s "http://127.0.0.1:$PORT$path")
  if [ "$got" != "$want" ]; then echo "FAIL $path → $got (기대 $want)"; FAIL=1; else echo "ok   $path → $got"; fi
done <<<"$CASES"
exit $FAIL
