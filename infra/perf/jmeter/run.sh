#!/usr/bin/env bash
# 사용: run.sh <seed|glp1> [-Jkey=value ...]
# 결과: /results/<UTC시각>-<label>/ — results.jtl · report/ · run.json · jmeter.log
set -euo pipefail

plan="${1:?plan 이름(seed|glp1)이 필요하다}"; shift
label="run"
profile="smoke"
for a in "$@"; do
  case "$a" in
    -Jlabel=*)   label="${a#-Jlabel=}" ;;
    -Jprofile=*) profile="${a#-Jprofile=}" ;;
  esac
done

# 부하 형태 → Concurrency Thread Group 속성 (초). steps=0 은 계단 없이 고르게 오르고, 1 은 처음부터 목표 인원이다. 사용자가 -J 로 주면 뒤에 오는 값이 이긴다
case "$profile" in
  smoke) shape=(-Jsteps=1 -Jrampup=0   -Jhold=60  -Jmeal.users=1 -Jread.users=1) ;;
  step)  shape=(-Jsteps=4 -Jrampup=720 -Jhold=180) ;;
  fixed) shape=(-Jsteps=0 -Jrampup=60  -Jhold=600) ;;
  *) echo "알 수 없는 profile: $profile (smoke|step|fixed)" >&2; exit 2 ;;
esac
[ "$plan" = "seed" ] && shape=()

out="/results/$(date -u +%Y%m%d-%H%M%S)-${label}"
mkdir -p "$out"

cat > "$out/run.json" <<EOT
{
  "plan": "$plan",
  "label": "$label",
  "profile": "$profile",
  "args": "$*",
  "gitSha": "${GIT_SHA:-unknown}",
  "target": "${TARGET_HOST:-api}:${TARGET_PORT:-8000}",
  "stubDelayMs": {"analyze": "${PERF_STUB_DELAY_ANALYZE_MS:-5000}", "feedback": "${PERF_STUB_DELAY_FEEDBACK_MS:-3000}", "jitter": "${PERF_STUB_DELAY_JITTER_MS:-0}"},
  "memLimit": "512m",
  "startedAt": "$(date -u +%Y-%m-%dT%H:%M:%SZ)"
}
EOT

jmeter -n \
  -t "/perf/plans/${plan}.jmx" \
  -l "$out/results.jtl" \
  -j "$out/jmeter.log" \
  -e -o "$out/report" \
  -Jtarget.host="${TARGET_HOST:-api}" -Jtarget.port="${TARGET_PORT:-8000}" \
  -Jresults.dir=/results -Jdata.dir=/perf/data \
  -Jprometheus.ip=0.0.0.0 -Jprometheus.port=9270 -Jprometheus.delay=15 -Jprometheus.save.threads=true \
  "${shape[@]}" "$@"

sed -i "s/\"startedAt\"/\"finishedAt\": \"$(date -u +%Y-%m-%dT%H:%M:%SZ)\",\n  \"startedAt\"/" "$out/run.json"
echo "결과: $out"
