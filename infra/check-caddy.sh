#!/usr/bin/env bash
# Caddyfile 이 두 upstream 형식(gate · gate_split)을 다 파싱하는지 로컬에서 확인한다. 배포에는 쓰지 않는다.
# 사용: infra/check-caddy.sh      (Docker 필요)
set -euo pipefail
cd "$(dirname "$0")"
TMP=$(mktemp -d)
trap 'rm -rf "$TMP"' EXIT
ROUTES=$(grep -vE '^[[:space:]]*(#|$)' caddy/java-routes | tr '\n' ' ')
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

# adapt 결과에서 분기를 구조로 확인한다 — 문자열이 어딘가에 있다고 통과시키면 경로가 Python 으로 가거나
# 순서가 뒤집혀도 놓친다. JSON 은 stdin 으로 읽는다.
PY=$(command -v python3 || command -v python)
read -r -d '' CHECK <<'PYEOF' || true
import json, sys
PYU, JAVA, ROUTES = "glp1-staging-api-blue:8000", "glp1-staging-api-java-blue:8000", sys.argv[1:]
sites = {}
for r in json.load(sys.stdin)["apps"]["http"]["servers"].popitem()[1]["routes"]:
    sites[r["match"][0]["host"][0]] = r

def inner(site):  # /health 가 있는 가장 안쪽 route 목록
    def walk(rs):
        for r in rs:
            for h in r.get("handle", []):
                if h["handler"] == "subroute":
                    if any(m.get("path") == ["/health"] for x in h["routes"] for m in x.get("match", [])):
                        return h["routes"]
                    found = walk(h["routes"])
                    if found:
                        return found
    return walk(site["handle"][0]["routes"])

def dial(r):
    h = r["handle"][0]
    return h["upstreams"][0]["dial"] if h["handler"] == "reverse_proxy" else h["handler"]

def find(rs, **want):  # 매처 키 집합이 want 와 같은 첫 route 의 위치
    for i, r in enumerate(rs):
        m = r.get("match", [{}])[0]
        if set(m) == set(want) and all(v is None or m[k] == v for k, v in want.items()):
            return i
    raise SystemExit("route 없음: %s" % want)

rs = inner(sites["staging.localhost"])
for k in ("header", "remote_ip"):
    j, p = find(rs, path=ROUTES, **{k: None}), find(rs, **{k: None})
    assert dial(rs[j]) == JAVA, "%s Java 경로가 Java upstream 으로 안 간다" % k
    assert dial(rs[p]) == PYU, "%s 일반 route 가 Python upstream 으로 안 간다" % k
    assert j < p, "%s Java 경로가 일반 route 보다 뒤에 있다" % k
for path in (["/health"], ["/web/*"]):
    assert dial(rs[find(rs, path=path)]) == PYU, "%s 는 Python 으로 가야 한다" % path
assert rs[-1]["handle"][0] == {"handler": "static_response", "status_code": 403}, "마지막이 403 이 아니다"
assert "-java-" not in json.dumps(sites["localhost"]), "운영 사이트가 Java upstream 으로 간다"

# gate 와 gate_split 의 공통 규칙이 같은지 — 스테이징에서 Java route 둘을 빼고 호스트 · 키 · upstream 이름을
# 맞추면 운영(gate) 사이트와 글자 하나까지 같아야 한다. 한쪽만 고치면 여기서 걸린다.
for k in ("header", "remote_ip"):
    del rs[find(rs, path=ROUTES, **{k: None})]
def norm(site, host, key, up):
    return (json.dumps(site, sort_keys=True).replace(host, "HOST").replace('"%s"' % key, '"KEY"')
            .replace(up, "UP"))
gate = norm(sites["localhost"], "localhost", "k", "glp1-prod-api-blue:8000")
split = norm(sites["staging.localhost"], "staging.localhost", "s", PYU)
assert gate == split, "gate 와 gate_split 의 공통 규칙이 다르다 — 두 블록을 같이 고친다"
PYEOF
"$PY" -I -c "$CHECK" $ROUTES <"$TMP/out.json"
echo "ok: gate · gate_split 모두 파싱 · 공통 규칙 같음, Java 경로 $ROUTES"
