#!/usr/bin/env bash
# bg-lib.sh 의 문자열 처리만 확인한다 (docker 를 부르지 않는다). 사용: bash infra/test-bg-lib.sh
# 배포에는 쓰지 않는다. 서버의 docker · Caddy 를 건드리는 함수는 셸 함수로 덮어 쓴다.
# 운영 검사는 괄호(서브셸) 안에서 ENV · UPSTREAM 을 바꾼다 — 밖으로 새지 않는 게 의도다.
# shellcheck disable=SC2031
set -euo pipefail
cd "$(dirname "$0")"
TMP=$(mktemp -d); trap 'rm -rf "$TMP"' EXIT
fail() { echo "FAIL: $*" >&2; exit 1; }

# 진짜 docker 가 불리면 바로 실패한다. has_java 검사에서만 서비스 목록을 흉내 낸다.
SERVICES=
docker() {
  [ "$*" = "compose -f docker-compose.prod.yml -f docker-compose.staging.yml --env-file .env.staging config --services" ] \
    || [ "$*" = "compose -f docker-compose.prod.yml --env-file .env.prod config --services" ] \
    || fail "docker 를 불렀다: $*"
  # shellcheck disable=SC2086  # 공백으로 나눠 한 줄에 하나씩
  printf '%s\n' $SERVICES
}

export GLP1_BG_DIR=$TMP ENV=staging
. ./bg-lib.sh

# 바꾸기 전 구현 (1e23810). 운영 경로가 글자 하나까지 같은지 비교한다.
old_write_upstream() { printf 'import gate %s:8000 {args[0]}\n' "$2" >"$1.tmp"; mv "$1.tmp" "$1"; }
old_serving() { sed -n 's/^import gate glp1-[a-z]*-api-\(blue\|green\):8000 .*/\1/p' "$1"; }

# 지금 caddy/java-routes 의 목록. 경로를 더하면 여기도 같이 고친다. 와일드카드(`*`)가 있어 아래 비교는 고정 문자열(-F)이다.
ROUTES='/api/v1/users/profile /api/v1/users/me /api/v1/user-states /api/v1/user-states/latest /api/v1/nutrition/candidates /api/v1/medications /api/v1/medications/* /api/v1/meals /api/v1/meals/calendar /api/v1/meals/*/items /api/v1/meals/*/items/*[^/] /api/v1/meals/*/items/*/nutrition /api/v1/meals/*[^/] /api/v1/meals/*/confirm /api/v1/meals/*/evaluation /api/v1/meals/*/feedback /api/v1/meals/*/feedback/suggestions /api/v1/meals/*/feedback/retry /api/v1/meals/*/satiety-checkins /api/v1/home /api/v1/dashboard /api/v1/insights/long-term /api/v1/insights/long-term/refresh /api/v1/chat/conversations /api/v1/chat/conversations/*[^/] /api/v1/chat/conversations/*/messages'

# --- 스테이징: 분기 줄 ---
caddy_has_split() { return 0; }
write_upstream "$TMP/a" glp1-staging-api-blue glp1-staging-api-java-blue
grep -qxF "import gate_split {args[0]} glp1-staging-api-blue:8000 glp1-staging-api-java-blue:8000 $ROUTES" "$TMP/a" \
  || fail "split 줄: $(cat "$TMP/a")"
write_upstream "$TMP/g" glp1-staging-api-green glp1-staging-api-java-green
grep -qxF "import gate_split {args[0]} glp1-staging-api-green:8000 glp1-staging-api-java-green:8000 $ROUTES" "$TMP/g" \
  || fail "green split 줄: $(cat "$TMP/g")"

write_upstream "$TMP/b" glp1-staging-api-blue ""
grep -qx 'import gate glp1-staging-api-blue:8000 {args\[0\]}' "$TMP/b" || fail "java 없음 → gate"

caddy_has_split() { return 1; }
write_upstream "$TMP/c" glp1-staging-api-blue glp1-staging-api-java-blue
grep -qx 'import gate glp1-staging-api-blue:8000 {args\[0\]}' "$TMP/c" || fail "Caddy 가 split 을 모르면 gate"
caddy_has_split() { return 0; }

# --- java_routes: CRLF 체크아웃 · 빈 목록 · 파일 없음 ---
mkdir -p "$TMP/crlf/caddy" "$TMP/empty/caddy" "$TMP/none"
printf '# 주석\r\n\r\n/api/v1/users/profile\r\n  # 들여쓴 주석\r\n/api/v1/users/me\r\n' >"$TMP/crlf/caddy/java-routes"
printf '# 주석만 있다\n\n   \n' >"$TMP/empty/caddy/java-routes"
# $(…) 로 비교하지 않는다 — Git Bash 의 명령 치환은 CR 을 지워 버려 서버(Linux)와 다르게 통과한다.
(cd "$TMP/crlf" && java_routes) >"$TMP/routes"
printf '/api/v1/users/profile /api/v1/users/me' >"$TMP/routes.want"
cmp -s "$TMP/routes" "$TMP/routes.want" || fail "CR 이 남는다: $(od -c "$TMP/routes")"
(cd "$TMP/crlf" && write_upstream "$TMP/r" glp1-staging-api-blue glp1-staging-api-java-blue)
grep -q $'\r' "$TMP/r" && fail "upstream 파일에 CR"
grep -qx 'import gate_split {args\[0\]} glp1-staging-api-blue:8000 glp1-staging-api-java-blue:8000 /api/v1/users/profile /api/v1/users/me' "$TMP/r" \
  || fail "CRLF 목록 split 줄: $(cat "$TMP/r")"
(cd "$TMP/empty" && write_upstream "$TMP/e" glp1-staging-api-blue glp1-staging-api-java-blue)
grep -qx 'import gate glp1-staging-api-blue:8000 {args\[0\]}' "$TMP/e" || fail "빈 java-routes → gate: $(cat "$TMP/e")"
(cd "$TMP/none" && write_upstream "$TMP/n" glp1-staging-api-blue glp1-staging-api-java-blue)
grep -qx 'import gate glp1-staging-api-blue:8000 {args\[0\]}' "$TMP/n" || fail "java-routes 없음 → gate: $(cat "$TMP/n")"

# --- serving_color: 두 줄 형식 · 두 색 · 옛 단일 api ---
[ "$(serving_color "$TMP/a")" = blue ] || fail "split 줄에서 색"
[ "$(serving_color "$TMP/g")" = green ] || fail "green split 줄에서 색"
[ "$(serving_color "$TMP/b")" = blue ] || fail "gate 줄에서 색"
write_upstream "$TMP/s" glp1-staging-api ""
[ -z "$(serving_color "$TMP/s")" ] || fail "옛 단일 api 는 빈 값"

# --- has_java · java_of ---
SERVICES='db caddy api-blue api-green api-java-blue api-java-green migrate worker ai'
has_java || fail "staging compose 에 Java 가 있다"
[ "$(java_of green)" = glp1-staging-api-java-green ] || fail "java_of green"
SERVICES='db caddy api-blue api-green migrate worker ai'
HAS_JAVA=  # 캐시를 비운다
has_java && fail "Java 서비스가 없으면 false"
[ -z "$(java_of blue)" ] || fail "Java 가 없으면 java_of 는 빈 값"

# --- 셸에서 물려받은 HAS_JAVA 는 무시한다 (운영에서 Java 가 켜지면 안 된다) ---
(
  export HAS_JAVA=yes
  ENV=prod
  . ./bg-lib.sh
  SERVICES='db caddy api-blue api-green migrate worker ai'
  has_java && fail "export HAS_JAVA=yes 가 운영에서 Java 를 켰다"
  [ -z "$(java_of blue)" ] || fail "export HAS_JAVA=yes 인데 운영 java_of 가 값을 냈다"
)

# --- java_task_types · java_worker_wanted: 셸 값이 .env 파일보다 앞서고, 비면 Java 워커를 띄우지 않는다 ---
(
  ENV_FILE="$TMP/worker.env"
  SERVICES='db caddy api-blue api-green api-java-blue api-java-green migrate worker worker-java ai'; HAS_JAVA=
  unset JAVA_TASK_TYPES
  printf 'DB_NAME=x\nJAVA_TASK_TYPES=meal.analyze\r\n' >"$ENV_FILE"
  [ "$(java_task_types)" = meal.analyze ] || fail "파일 값(CRLF): $(java_task_types)"
  java_worker_wanted || fail "값이 있으면 Java 워커를 띄운다"
  printf 'JAVA_TASK_TYPES="meal.analyze, meal.other"\n' >"$ENV_FILE"
  [ "$(java_task_types)" = "meal.analyze,meal.other" ] || fail "따옴표 · 공백: $(java_task_types)"
  printf 'JAVA_TASK_TYPES=\n' >"$ENV_FILE"
  [ -z "$(java_task_types)" ] || fail "빈 값"
  java_worker_wanted && fail "빈 값이면 Java 워커를 띄우지 않는다"
  printf 'DB_NAME=x\n' >"$ENV_FILE"
  java_worker_wanted && fail "키가 없으면 Java 워커를 띄우지 않는다"
  (JAVA_TASK_TYPES=meal.analyze; [ "$(java_task_types)" = meal.analyze ] || fail "셸 값이 앞선다")
  printf 'JAVA_TASK_TYPES=meal.analyze\n' >"$ENV_FILE"
  (JAVA_TASK_TYPES=; [ -z "$(java_task_types)" ] || fail "셸의 빈 값이 파일을 이긴다")
  # Java 서비스가 없는 환경(운영)에서는 값이 있어도 띄우지 않는다
  SERVICES='db caddy api-blue api-green migrate worker ai'; HAS_JAVA=
  if java_worker_wanted; then fail "운영(Java 없음)에서 Java 워커를 띄운다"; fi
)

# --- export 접두 · 앞 공백 · 운영(Java 없음)에서 값이 차 있으면 거부 ---
(
  ENV_FILE="$TMP/worker2.env"; unset JAVA_TASK_TYPES
  printf '  export JAVA_TASK_TYPES=meal.analyze
' >"$ENV_FILE"
  [ "$(java_task_types)" = meal.analyze ] || fail "export 접두: $(java_task_types)"
  require_empty_task_types_without_java "" 2>/dev/null && fail "Java 없는데 값이 차 있으면 거부해야 한다"
  require_empty_task_types_without_java 1 || fail "Java 가 있으면 통과"
  printf 'JAVA_TASK_TYPES=
' >"$ENV_FILE"
  require_empty_task_types_without_java "" || fail "빈 값이면 통과"
)

# --- 운영: 바꾸기 전과 글자 하나까지 같다 ---
(
  ENV=prod
  . ./bg-lib.sh
  # 운영에서는 Caddy 를 들여다보지 않는다 — 불리면 실패
  caddy_has_split() { fail "운영에서 caddy_has_split 을 불렀다"; }
  SERVICES='db caddy api-blue api-green migrate worker ai'; HAS_JAVA=
  for c in glp1-prod-api glp1-prod-api-blue glp1-prod-api-green glp1-staging-api; do
    write_upstream "$TMP/new" "$c"; old_write_upstream "$TMP/old" "$c"
    cmp -s "$TMP/new" "$TMP/old" || fail "운영 write_upstream 이 달라졌다: $c"
    [ "$(serving_color "$TMP/new")" = "$(old_serving "$TMP/old")" ] || fail "운영 serving_color 가 달라졌다: $c"
  done
  # switch_to 는 Java 를 끌 인자가 없어도 운영에서 gate 한 줄을 쓴다
  caddy_reload() { :; }
  mkdir -p "$TMP/upstreams"; old_write_upstream "$UPSTREAM" glp1-prod-api-blue
  for c in green blue; do
    switch_to "$c"; old_write_upstream "$TMP/old" "glp1-prod-api-$c"
    cmp -s "$UPSTREAM" "$TMP/old" || fail "운영 switch_to $c: $(cat "$UPSTREAM")"
  done
  [ ! -e "$UPSTREAM.bak" ] || fail ".bak 이 남았다"
  # reload 실패면 파일을 되돌린다 (기존 동작)
  caddy_reload() { return 1; }
  cp "$UPSTREAM" "$TMP/before"
  switch_to green 2>/dev/null && fail "reload 실패인데 성공"
  cmp -s "$UPSTREAM" "$TMP/before" || fail "reload 실패 후 되돌리지 않았다"
)

# --- 스테이징 switch_to: 두 번째 인자로 Java 를 끈다 (bg-switch 의 첫 Java 롤백) ---
# 위 괄호 안(운영)에서 바꾼 ENV · UPSTREAM 은 밖으로 새지 않는다 — 여기서는 다시 스테이징 값이다.
caddy_reload() { :; }
SERVICES='db caddy api-blue api-green api-java-blue api-java-green migrate'; HAS_JAVA=
ensure_upstreams
switch_to green
[ "$(cat "$UPSTREAM")" = "import gate_split {args[0]} glp1-staging-api-green:8000 glp1-staging-api-java-green:8000 $ROUTES" ] \
  || fail "staging switch_to green: $(cat "$UPSTREAM")"
switch_to blue ""
[ "$(cat "$UPSTREAM")" = 'import gate glp1-staging-api-blue:8000 {args[0]}' ] || fail "Java 를 끈 switch_to: $(cat "$UPSTREAM")"
echo ok
