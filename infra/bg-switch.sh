#!/usr/bin/env bash
# Blue/Green 롤백 (contracts/Deployment.md J5). 정지해 둔 옛 쪽을 다시 띄우고 Caddy 를 그쪽으로
# 돌린다. 다시 빌드하지 않으므로 몇 초 안에 끝난다. 다시 부르면 그 반대로 돌아간다.
#
# 사용: infra/bg-switch.sh prod|staging
#
# DB 는 되돌리지 않는다. J4(Expand / Contract)를 지킨 마이그레이션이면 옛 코드가 새 스키마에서도
# 돈다. 지키지 않았으면 이 방법이 안 된다 — Deployment.md G절(downgrade 후 이전 버전 배포)을 따른다.
set -euo pipefail
cd "$(dirname "$0")"
ENV=${1:?prod 또는 staging}
# deploy.sh 와 같은 잠금. 배포 중이면 끝날 때까지 기다린다.
exec 9>/tmp/glp1-deploy.lock
flock 9
. ./bg-lib.sh

[ -f "$STATE" ] || { echo "상태 파일이 없다: $STATE" >&2; exit 1; }
# shellcheck source=/dev/null
. "$STATE"
check_state
TARGET=$(other "$ACTIVE")
TARGET_TAG=$(tag_of "$TARGET")
[ -n "$TARGET_TAG" ] || { echo "되돌릴 쪽이 없다 (첫 전환 직후)" >&2; exit 1; }
docker image inspect "glp1-$ENV-be:$TARGET_TAG" >/dev/null 2>&1 || {
  echo "이미지가 없다: glp1-$ENV-be:$TARGET_TAG — 지워졌으면 deploy.sh <이전 버전> 으로 다시 배포한다" >&2
  exit 1
}
export BLUE_TAG GREEN_TAG BE_TAG=$TARGET_TAG
# Java api 쌍(스테이징만). 운영 compose 에는 없어 둘 다 빈 값이고 아래 명령은 예전 그대로다.
# Java 를 처음 넣은 배포를 되돌리면 옛 쪽엔 Java 이미지가 없다 — 그때는 Python 만으로 되돌린다(분기 없음).
JAVA='' JAVA_TARGET=''
if has_java; then
  JAVA=1
  if docker image inspect "glp1-$ENV-be-java:$TARGET_TAG" >/dev/null 2>&1; then JAVA_TARGET=1; fi
fi
require_empty_task_types_without_java "$JAVA" || exit 1
echo "롤백: $ENV $ACTIVE → $TARGET ($TARGET_TAG)"
if [ -n "$JAVA" ] && [ -z "$JAVA_TARGET" ]; then
  echo "glp1-$ENV-be-java:$TARGET_TAG 이미지가 없다 — Python 만 되돌리고 Java 경로도 Python 이 받는다"
fi

"${COMPOSE[@]}" up -d --wait --no-deps "api-$TARGET" ${JAVA_TARGET:+"api-java-$TARGET"}
caddy_can_reach "$TARGET"
[ -z "$JAVA_TARGET" ] || caddy_can_reach_java "$TARGET"
switch_to "$TARGET" "${JAVA_TARGET:+glp1-$ENV-api-java-$TARGET}"
write_state "$TARGET"

# 워커도 같은 버전으로 맞춘다. 옛 api 를 내린 뒤에 띄워야 api 별칭이 한쪽만 가리킨다 (bg-deploy.sh 와 같다).
# ai 는 되돌리지 않는다 — 롤백 뒤에는 새 ai 가 옛 api 의 /internal 을 부른다 (Deployment.md J4).
"${COMPOSE[@]}" stop worker ${JAVA:+worker-java}
sleep 15
# 옛 쪽 Java 도 내린다 — Java 없이 되돌렸으면 Caddy 가 더는 그쪽으로 보내지 않는다.
"${COMPOSE[@]}" stop -t 30 "api-$ACTIVE" ${JAVA:+"api-java-$ACTIVE"}
"${COMPOSE[@]}" up -d --wait --no-deps worker
# Java 워커도 TARGET 색 이미지로 다시 올린다 (JAVA_TASK_TYPES 가 있을 때만 — 비면 Python worker 가 전부 맡는다).
if java_worker_wanted; then
  if [ -n "$JAVA_TARGET" ]; then
    WORKER_JAVA_TAG=$TARGET_TAG "${COMPOSE[@]}" up -d --wait --no-deps worker-java
  else
    echo "경고: worker-java 를 띄우지 못했다 — JAVA_TASK_TYPES 를 비우고 worker 를 재기동해야 그 타입이 처리된다" >&2
  fi
fi
echo "완료: $ENV → $TARGET ($TARGET_TAG)"
