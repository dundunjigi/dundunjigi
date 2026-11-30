#!/usr/bin/env bash
# Caddyfile 이 두 upstream 형식(gate · gate_split)을 다 파싱하는지 로컬에서 확인한다. 배포에는 쓰지 않는다.
# 사용: infra/check-caddy.sh      (Docker 필요)
set -euo pipefail
cd "$(dirname "$0")"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
ROUTES=$(grep -vE '^\s*(#|$)' caddy/java-routes | tr '\n' ' ')
mkdir -p "$TMP/up"
printf 'import gate glp1-prod-api-blue:8000 {args[0]}\n' >"$TMP/up/prod.caddy"
printf 'import gate_split {args[0]} glp1-staging-api-blue:8000 glp1-staging-api-java-blue:8000 %s\n' "$ROUTES" >"$TMP/up/staging.caddy"

# Windows Git Bash 는 컨테이너 경로를 멋대로 바꾸고 마운트 경로도 윈도 형식이어야 한다.
CONF=$PWD/caddy UP=$TMP/up
if command -v cygpath >/dev/null 2>&1; then
  export MSYS_NO_PATHCONV=1
  CONF=$(cygpath -w "$CONF") UP=$(cygpath -w "$UP")
fi
docker run --rm \
  -e DOMAIN=localhost -e DEMO_KEY=k -e ALLOWED_IPS=127.0.0.1/32 -e STAGING_DOMAIN=staging.localhost -e STAGING_DEMO_KEY=s \
  -v "$CONF:/etc/caddy:ro" -v "$UP:/etc/caddy-upstreams:ro" \
  caddy:2.11.7-alpine caddy adapt --config /etc/caddy/Caddyfile >"$TMP/out.json"

# Java 경로가 실제로 Java upstream 으로 가는지, 나머지는 Python 에 남는지 adapt 결과에서 확인
grep -q 'glp1-staging-api-java-blue:8000' "$TMP/out.json"
for r in $ROUTES; do grep -q "\"$r\"" "$TMP/out.json"; done
grep -q 'glp1-prod-api-blue:8000' "$TMP/out.json"
grep -q '"/health"' "$TMP/out.json"
grep -q '"/web/\*"' "$TMP/out.json"
grep -q '"status_code": *403' "$TMP/out.json"
echo "ok: gate · gate_split 모두 파싱, Java 경로 $ROUTES"
