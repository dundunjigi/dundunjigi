# 성능테스트

JMeter 로 부하를 걸고 Prometheus + Grafana 로 본다. 설계 배경은 PR 본문.
처음이라면 그림으로 푼 해설 [perf-explained.html](perf-explained.html) 을 먼저 본다 — GitHub 에서는 소스만 보이니 받아서 브라우저로 연다.

## 처음 세팅

부하를 돌려 보는 데 필요한 것은 [Docker Desktop](https://www.docker.com/products/docker-desktop/) 뿐이다(켜 둔다).
JMeter · Prometheus · Grafana 는 컨테이너로 뜨니 **따로 설치하지 않는다.**

호스트 포트 8000 · 3000 · 9090 이 비어 있어야 한다. 명령은 PowerShell 기준이고, 저장소 루트에서 시작해 **같은 창**에서 차례로 친다.

```powershell
cd infra
# 개발용 구성이 떠 있으면 내린다 (데이터는 남는다)
docker compose -f docker-compose.java-only.yml down
$env:COMPOSE_FILE = "docker-compose.java-only.yml;docker-compose.perf.yml"
# 첫 빌드는 Flutter 웹까지 만들어 오래 걸린다
docker compose up -d --build

# 공공 영양DB — 처음 한 번만
docker compose cp seed/food_refs_20260828.dump db:/tmp/food_refs.dump
docker compose exec -T db pg_restore -U glp1 -d glp1_dev --data-only --no-owner /tmp/food_refs.dump

# 테스트 사용자 → 1분짜리 동작 확인
docker compose --profile load run --rm --use-aliases jmeter seed "-Jmeal.users=1" "-Jread.users=1"
docker compose --profile load run --rm --use-aliases jmeter glp1 "-Jprofile=smoke" "-Jlabel=smoke"
```

마지막 명령이 찍는 `결과: /results/…` 는 호스트의 `infra/perf/results/…` 다. 그 안의 `report/index.html` 이 열리고 오류가 0% 면 끝이다.

- **`COMPOSE_FILE` 은 창마다 다시 준다.** 빠지면 개발용 DB 구성(`docker-compose.yml`)을 건드린다. cmd 는 `set "COMPOSE_FILE=docker-compose.java-only.yml;docker-compose.perf.yml"`, Git Bash 는 `export COMPOSE_FILE="docker-compose.java-only.yml;docker-compose.perf.yml" MSYS_NO_PATHCONV=1`. Mac · Linux 는 `export` 를 쓰고 `;` 대신 `:` 로 잇는다.
- **`-J…` 인자는 따옴표로 감싼다.** PowerShell 은 `-Jmeal.users=1` 을 점에서 둘로 쪼갠다.

JMeter 를 PC 에 설치하는 것은 부하 계획(`.jmx`)을 고칠 때뿐이다 — 「계획(.jmx) 고치기」.

## 한 번에 보기

| 무엇 | 주소 |
|---|---|
| Grafana 대시보드 | http://127.0.0.1:3000/d/glp1-perf |
| Prometheus | http://127.0.0.1:9090 |
| 결과 | `infra/perf/results/<UTC시각>-<label>/report/index.html` |

## 순서 (매번 같은 상태에서 시작)

명령은 PowerShell 기준이다. `infra/` 에서, `COMPOSE_FILE` 을 준 창에서 친다(「처음 세팅」).

1. 초기화 — `docker compose -f docker-compose.java-only.yml -f docker-compose.perf.yml down -v` 후 `docker compose up -d --build`
   (`-f` 를 적어 준다. `COMPOSE_FILE` 이 빠진 창에서 `down -v` 만 치면 **개발용 DB 가 지워진다**)
   (`down -v` 는 Prometheus·Grafana 기록(볼륨 `prometheus-data`, `grafana-data`)도 지운다. 지난 그래프를 남기려면 DB 만 지운다: `docker compose down` 후 `docker volume rm glp1-perf_db-data`)
   (jmeter 는 `load` 프로필이라 `up --build` 로는 다시 빌드되지 않는다. `jmeter/run.sh` · `jmeter/Dockerfile` 을 고쳤으면 `docker compose --profile load build jmeter`)
2. 공공 영양DB 시드:
   ```powershell
   docker compose cp seed/food_refs_20260828.dump db:/tmp/food_refs.dump
   docker compose exec -T db pg_restore -U glp1 -d glp1_dev --data-only --no-owner /tmp/food_refs.dump
   ```
3. 사용자 시드 — ai-stub 지연 0 으로. 지연 환경변수는 `up` 과 `run` **둘 다** 같은 창에 있어야 한다
   (`run.json` 의 지연 기록은 jmeter 컨테이너의 환경변수에서 나온다):
   ```powershell
   $env:PERF_STUB_DELAY_ANALYZE_MS = "0"; $env:PERF_STUB_DELAY_FEEDBACK_MS = "0"
   docker compose up -d ai-stub
   docker compose --profile load run --rm --use-aliases jmeter seed "-Jmeal.users=40" "-Jread.users=160"
   Remove-Item Env:PERF_STUB_DELAY_ANALYZE_MS, Env:PERF_STUB_DELAY_FEEDBACK_MS
   ```
   큐가 비었는지 확인: `docker compose exec db psql -U glp1 -d glp1_dev -c "select status, count(*) from task_queue group by 1"` → 출력에 `PENDING` 행이 없으면 통과
4. 지연을 되돌린다 — `docker compose up -d ai-stub` (기본 인식 5s · 피드백 3s)
5. 부하:
   ```powershell
   $env:GIT_SHA = git rev-parse --short HEAD
   docker compose --profile load run --rm --use-aliases jmeter glp1 "-Jprofile=step" "-Jmeal.users=8" "-Jread.users=32" "-Jlabel=baseline"
   ```

`jmeter` 서비스는 `run` 할 때마다 `--use-aliases` 가 필요하다. 없으면 Prometheus 가 `jmeter:9270` 을 찾지 못해 부하 쪽 지표가 빈다.
시드 인원이 그룹별 부하 인원 이상이어야 스레드마다 서로 다른 사용자를 쓴다(CSV 는 "Current thread group" 공유 + recycle 이라, 시드 인원이 부하 인원보다 적으면 같은 사용자를 여러 스레드가 쓰게 되어 결과가 섞인다).

## 실행 조합

| 목적 | 인자 |
|---|---|
| 동작 확인 | `"-Jprofile=smoke"` |
| A 만 (끼니 기록) | `"-Jread.users=0" "-Jmeal.users=N"` |
| B 만 (조회) | `"-Jmeal.users=0" "-Jread.users=N"` |
| 섞기 8:2 | `"-Jread.users=32" "-Jmeal.users=8"` |
| 용량 산정 | `"-Jprofile=step"` — 목표 인원까지 4계단(램프업 720초, 계단당 3분). 마지막 인원을 3분 더 유지해 모두 약 15분 |
| 전후 비교 | `"-Jprofile=fixed"` — 1분 동안 고르게 올린 뒤(계단 없음) 10분 유지 |

지연 바꾸기: `PERF_STUB_DELAY_ANALYZE_MS` · `PERF_STUB_DELAY_FEEDBACK_MS` · `PERF_STUB_DELAY_JITTER_MS` (ms) 를 `$env:이름 = "값"` 으로 주고 `docker compose up -d ai-stub`,
이어서 같은 창에서 jmeter `run` 을 한다.

## 판정 기준

오류율 < 1% · 조회 p95 < 500ms · 업로드 p95 < 1s · `meal_e2e` p95 < 30s · 「가장 오래 기다린 작업」이 한 계단 내내 늘기만 하지 않을 것.
처음 1~2분(JIT 예열)은 판정에서 뺀다. 최종 수치는 JMeter HTML 리포트(`results/<UTC시각>-<label>/report/index.html`)에서 가져온다(Grafana 의 p95 는 근사치).
HTML 리포트의 Total 은 `meal_e2e` 를 빼고 실제 요청만 센다. Grafana 오류율은 `meal_e2e` 도 함께 세서, 실패한 끼니 흐름을 두 번 센다 — 실패한 요청 한 번, `meal_e2e` 한 번. 오류는 라벨별로 판단한다.

## 계획(.jmx) 고치기

`jmeter/plans/*.jmx` 는 호스트의 JMeter GUI 로 고친다.

- JMeter 5.6.3 · Plugins Manager 2.0
- 플러그인 "Custom Thread Groups" 3.1.1 — Plugins Manager 로 설치
- jmeter-prometheus-plugin **0.7.1** — GitHub 릴리스의 jar 를 `lib/ext` 에 넣는다(Plugins Manager 가 주는 0.6.0 은 쓰지 않는다)
- GUI 에서 ▶ 를 누르지 않는다. 실행은 항상 컨테이너로 한다.

## PC 2대

> 아직 실제로 돌려 보지 않은 절차다.

- 대상 PC: `$env:JAVA_ONLY_BIND = "0.0.0.0"; docker compose up -d` — 인증이 없으니 믿을 수 있는 네트워크에서만.
- JMeter PC: `$env:TARGET_HOST = "<대상 IP>"; docker compose --profile load run --rm --use-aliases -p 9270:9270 jmeter glp1 ...`
  (`docker compose run` 은 서비스의 `ports:` 를 열지 않으므로 이 `-p` 가 유일한 바인딩이고, 모든 인터페이스에서 받는다 — 원격 Prometheus 가 붙으려면 필요하다.)
  (`results/seed/*.csv` 를 대상 PC 에서 복사해 둔다)
- 대상 PC 의 `perf/prometheus/prometheus.yml` 에서 `jmeter` 대상을 `<JMeter PC IP>:9270` 으로 바꾸고 `docker compose restart prometheus`.

## 주의

- Docker Desktop 에서는 부하 발생기와 대상이 CPU 를 나눠 쓴다. 로컬 수치는 **전후 비교용** 이다.
- cAdvisor 는 `--profile cadvisor` 로 띄운다. WSL2 에서는 비어 있을 수 있다.
- Grafana 는 익명 Admin 이고 로그인 화면이 없다. 127.0.0.1 에만 바인딩하기 때문에 안전하다 — 3000 포트를 다른 곳에 열지 않는다.
- ai-stub 은 `X-Stub-Scenario` 를 확인한 **뒤** 지연을 건다. `ERROR_500` 은 바로 응답하고 `BLOCKED` 는 지연된다. 부하 테스트는 SUCCESS 만 쓴다.
- `jmeter/data/` 의 업로드 사진은 합성 이미지다(ai-stub 은 내용을 보지 않는다). 실제 AI 를 재려면 실제 음식 사진으로 바꾼다.
- 대기열 패널이 0 으로 평평하면 큐가 빈 것이다(쿼리의 `or vector(0)` 대체값).
- 결과 폴더는 git 에 올리지 않는다.
