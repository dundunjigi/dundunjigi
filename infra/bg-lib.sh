# bg-deploy.sh · bg-switch.sh 가 함께 쓰는 Blue/Green 도우미. 직접 실행하지 않고 source 한다.
# source 하기 전에 ENV(prod | staging)를 정하고, infra/ 에서 부른다.
#
# 배포 상태는 git 밖 /opt/glp1-bg 에 둔다 — 운영(/opt/glp1)·스테이징(/opt/glp1-staging)
# checkout 이 따로 있고, git checkout 이 상태를 건드리면 안 된다.
#   <env>.env               ACTIVE=blue|green, BLUE_TAG, GREEN_TAG
#   upstreams/<env>.caddy   지금 받는 쪽 한 줄. 운영 Caddy 가 /etc/caddy-upstreams 로 읽는다

BG_DIR=${GLP1_BG_DIR:-/opt/glp1-bg}
# compose 의 caddy 마운트도 같은 경로를 보게 한다 (로컬 검증에서 경로를 바꿀 때)
export GLP1_BG_DIR=$BG_DIR
# 운영 Caddy 하나가 운영·스테이징 두 사이트를 맡는다
CADDY=glp1-prod-caddy

case "$ENV" in
  prod) ENV_FILE=.env.prod; COMPOSE=(docker compose -f docker-compose.prod.yml --env-file "$ENV_FILE") ;;
  staging) ENV_FILE=.env.staging; COMPOSE=(docker compose -f docker-compose.prod.yml -f docker-compose.staging.yml --env-file "$ENV_FILE") ;;
  *) echo "환경은 prod 또는 staging 이다: $ENV" >&2; exit 1 ;;
esac
# has_java 의 캐시. 셸에서 물려받은 값(export HAS_JAVA=yes)이 운영에서 Java 를 켜지 못하게 여기서 비운다.
HAS_JAVA=
STATE=$BG_DIR/$ENV.env
UPSTREAM=$BG_DIR/upstreams/$ENV.caddy

other() { [ "$1" = blue ] && echo green || echo blue; }

tag_of() { [ "$1" = blue ] && echo "$BLUE_TAG" || echo "$GREEN_TAG"; }

# 임시 파일에 쓰고 mv 로 바꾼다 — 중간에 끊겨도 반쯤 쓴 파일이 남지 않는다.
write_state() { # ACTIVE
  printf 'ACTIVE=%s\nBLUE_TAG=%s\nGREEN_TAG=%s\n' "$1" "$BLUE_TAG" "$GREEN_TAG" >"$STATE.tmp"
  mv "$STATE.tmp" "$STATE"
}

# Java api 쌍이 있는 환경인가 (스테이징만). 운영 compose 에는 없다 — 운영 배포 경로는 그대로다.
# grep -q 는 쓰지 않는다 — 먼저 끝나면 compose 가 SIGPIPE 로 죽고 pipefail 이 그걸 "없다" 로 읽는다.
# 한 번만 묻고 기억한다 (switch_to 가 다시 부른다).
has_java() {
  if [ -z "${HAS_JAVA:-}" ]; then
    if "${COMPOSE[@]}" config --services | grep -x api-java-blue >/dev/null; then HAS_JAVA=yes; else HAS_JAVA=no; fi
  fi
  [ "$HAS_JAVA" = yes ]
}

# Java 워커에 넘길 작업 타입 (JAVA_TASK_TYPES). compose 와 같은 우선순위다 — 셸 값이 .env 파일보다 앞선다.
# 값 앞뒤 공백 · CR · 따옴표는 지운다. 없거나 비면 빈 값 (= Java 워커 없이 Python worker 가 전부 집는다).
java_task_types() {
  local v
  if [ -n "${JAVA_TASK_TYPES+x}" ]; then
    v=$JAVA_TASK_TYPES
  else
    # compose 의 dotenv 처럼 앞 공백과 `export ` 접두를 받아들인다
    v=$({ grep -E '^[[:space:]]*(export[[:space:]]+)?JAVA_TASK_TYPES=' "$ENV_FILE" 2>/dev/null || true; } | tail -n 1 | sed -E 's/^[^=]*=//')
  fi
  v=${v//$'\r'/}; v=${v//\"/}; v=${v//\'/}; v=${v// /}
  printf '%s' "$v"
}

# Java 워커가 없는 환경(운영)에서 JAVA_TASK_TYPES 가 차 있으면 Python worker 가 그 타입을 영영 집지 않는다.
# 인자: Java 서비스가 있으면 비어 있지 않은 값 (bg-deploy.sh · bg-switch.sh 의 $JAVA). 걸리면 아무것도 바꾸기 전에 멈춘다.
require_empty_task_types_without_java() { # JAVA
  if [ -z "${1:-}" ] && [ -n "$(java_task_types)" ]; then
    echo "JAVA_TASK_TYPES 는 Java 워커가 없는 $ENV 에서 비어 있어야 한다" >&2
    return 1
  fi
}

# Java 워커를 띄워야 하는가: Java 서비스가 있는 환경이고 JAVA_TASK_TYPES 가 비어 있지 않다.
# 비어 있으면 띄우지 않는다 — Java 워커는 빈 값이면 기동을 거부하고, 그때는 Python worker 가 전부 맡는다.
java_worker_wanted() { has_java && [ -n "$(java_task_types)" ]; }

# 운영 Caddy 가 (gate_split) 을 아는가. Caddyfile 은 운영 checkout 에서 마운트되므로 main 릴리스 전에는 없다.
caddy_has_split() { docker exec "$CADDY" grep -q '^(gate_split)' /etc/caddy/Caddyfile 2>/dev/null; }

# caddy/java-routes 의 경로들 (주석 · 빈 줄 제외), 공백으로 잇는다. 파일이 없거나 비면 빈 값.
# CR 을 지운다 — 저장소는 LF 지만 Windows 체크아웃은 CRLF 로 받아 경로 끝에 \r 이 붙는다.
java_routes() {
  [ -f caddy/java-routes ] || return 0
  tr -d '\r' <caddy/java-routes | { grep -vE '^[[:space:]]*(#|$)' || true; } | tr '\n' ' ' | sed 's/ *$//'
}

# {args[0]} 은 Caddyfile 사이트 블록이 넘긴 데모 키다. 키는 Caddy 가 풀므로 파일에는 글자 그대로 둔다.
# Java 컨테이너가 있고 Caddy 가 gate_split 을 알고 경로가 하나라도 있으면 분기, 아니면 기존 gate 한 줄.
# Java 를 넘기지 않으면(운영 · ensure_upstreams) Caddy 도 들여다보지 않고 예전과 같은 줄을 쓴다.
write_upstream() { # 파일 python컨테이너 [java컨테이너]
  local routes=""
  if [ -n "${3:-}" ] && caddy_has_split; then routes=$(java_routes); fi
  if [ -n "$routes" ]; then
    printf 'import gate_split {args[0]} %s:8000 %s:8000 %s\n' "$2" "$3" "$routes" >"$1.tmp"
  else
    printf 'import gate %s:8000 {args[0]}\n' "$2" >"$1.tmp"
  fi
  mv "$1.tmp" "$1"
}

# upstream 파일이 가리키는 Python 색 (gate · gate_split 둘 다). 옛 단일 api 면 빈 값.
serving_color() { # 파일
  sed -n 's/^import gate\(_split {args\[0\]}\)\{0,1\} glp1-[a-z]*-api-\(blue\|green\):8000 .*/\2/p' "$1"
}

# Caddyfile 이 두 파일을 다 import 한다. 하나라도 없으면 Caddy 설정 전체가 파싱에 실패한다.
# 아직 첫 전환을 하지 않은 환경은 옛 단일 api(glp1-<env>-api)를 가리킨다 — 운영 첫 전환으로
# 새 Caddy 가 떠도 스테이징은 첫 전환 전까지 옛 api 로 계속 받는다.
ensure_upstreams() {
  mkdir -p "$BG_DIR/upstreams"
  local e
  for e in prod staging; do
    [ -f "$BG_DIR/upstreams/$e.caddy" ] || write_upstream "$BG_DIR/upstreams/$e.caddy" "glp1-$e-api"
  done
}

# 상태 파일의 ACTIVE 와 Caddy 가 실제로 받는 쪽(upstream 파일)이 같은지. 전환(reload)과 상태 기록
# 사이에 끊기면 둘이 어긋나고, 그대로 진행하면 지금 받는 쪽 컨테이너를 다시 만들거나 내린다.
# 첫 전환(ACTIVE 가 빈 값)이면 upstream 은 옛 단일 api 여야 한다 — 다만 지난 첫 전환이 Caddy 를 띄운 뒤
# 확인에서 실패했으면 upstream 은 blue 인데 blue 는 내려가 있다. 받는 사용자가 없으므로 그대로 진행한다.
check_state() {
  local serving
  serving=$(serving_color "$UPSTREAM")
  [ "$serving" = "$ACTIVE" ] && return 0
  if [ -z "$ACTIVE" ] && [ "$(docker container inspect -f '{{.State.Running}}' "glp1-$ENV-api-$serving" 2>/dev/null)" != true ]; then
    return 0
  fi
  echo "상태 파일은 ACTIVE=${ACTIVE:-(없음)} 인데 Caddy 는 ${serving:-옛 단일 api} 로 받는다 — 지난 배포·롤백이 전환 직후 끊겼다." >&2
  echo "$UPSTREAM 과 docker ps 를 보고 $STATE 를 맞춘 뒤 다시 실행한다" >&2
  return 1
}

caddy_reload() { docker exec "$CADDY" caddy reload --config /etc/caddy/Caddyfile; }

# Caddy 안에서 그쪽 api 에 직접 닿고 DB 까지 붙는지. 컨테이너 healthcheck 는 자기 안에서만 본다.
caddy_can_reach() { # color
  docker exec "$CADDY" wget -qO /dev/null "http://glp1-$ENV-api-$1:8000/health/ready"
}
caddy_can_reach_java() { # color
  docker exec "$CADDY" wget -qO /dev/null "http://glp1-$ENV-api-java-$1:8000/health/ready"
}

# 그 색의 Java 컨테이너 이름. Java 가 없는 환경이면 빈 값
java_of() { if has_java; then echo "glp1-$ENV-api-java-$1"; fi; }

# 운영 Caddy 컨테이너가 있는지 (정지 상태 포함). 없으면 새 서버다 — 받던 쪽도 없다.
caddy_exists() { docker container inspect "$CADDY" >/dev/null 2>&1; }

# 운영 Caddy 가 upstream 파일을 읽는 새 구성으로 떠 있는지 (첫 전환 전의 옛 Caddy 는 아니다)
caddy_is_bg() { docker exec "$CADDY" test -d /etc/caddy-upstreams 2>/dev/null; }

# upstream 을 바꾸고 reload. 진행 중인 요청은 옛 설정으로 끝까지 처리된다.
# reload 가 실패하면 Caddy 는 옛 설정으로 계속 돈다. 파일도 되돌린다 — 깨진 파일을 남기면
# 다른 환경의 다음 reload 까지 실패한다.
# 두 번째 인자를 넘기면(빈 값 포함) 그 Java 컨테이너를 쓴다 — 빈 값이면 Java 없이 gate 한 줄.
# bg-switch 가 Java 이미지가 없는 쪽(첫 Java 배포 전)으로 되돌릴 때 쓴다.
switch_to() { # color [java컨테이너]
  cp "$UPSTREAM" "$UPSTREAM.bak"
  write_upstream "$UPSTREAM" "glp1-$ENV-api-$1" "${2-$(java_of "$1")}"
  if ! caddy_reload; then
    mv "$UPSTREAM.bak" "$UPSTREAM"
    echo "Caddy reload 실패 — upstream 을 되돌렸다" >&2
    return 1
  fi
  rm -f "$UPSTREAM.bak"
}

# glp1-<env>-be(-java) 중 blue · green 이 쓰는 태그만 남긴다 (롤백할 이미지 하나 + 지금 이미지).
# Java 이미지가 없는 환경(운영)에서는 목록이 비어 아무것도 안 한다.
prune_be_images() {
  local tag repo
  for repo in "glp1-$ENV-be" "glp1-$ENV-be-java"; do
    docker images "$repo" --format '{{.Tag}}' | while read -r tag; do
      [ "$tag" = "$BLUE_TAG" ] || [ "$tag" = "$GREEN_TAG" ] \
        || docker rmi "$repo:$tag" >/dev/null || true
    done
  done
}
