# infra — 로컬 실행 환경

Docker Compose 파일과 공공 영양DB 시드를 둔다. **지금은 배포 구성이 없다** — 아래 [배포](#배포).

| 파일 | 서비스 | 호스트 포트 | 쓰는 때 |
|---|---|---|---|
| `docker-compose.java-only.yml` | `db` · `api` · `worker` · `ai-stub` | 8000 (api) | 전체 흐름. 표준 로컬 구성 |
| `docker-compose.ai.yml` | `ai` | 8002 | 실제 AI(LLM 호출). `ai/.env` 에 LLM 키 · URL 이 있어야 한다 |
| `docker-compose.yml` | `db` | 5433 | BE 를 호스트에서 `bootRun` 할 때의 DB |
| `docker-compose.ai-stub.yml` | `ai-stub` | 8001 | `bootRun` 할 때 키 없이 고정 응답 · 실패 경로 확인 |
| `smoke-java-only.py` | — | — | 전체 흐름 확인 스크립트 |
| `seed/` | — | — | 공공 영양DB(`food_refs`) 덤프 |
| `perf/` | — | 3000 · 9090 | 성능테스트 (JMeter · Prometheus · Grafana) — [perf/README.md](perf/README.md) |

---

## 전체 띄우기

DB · BE api · BE 워커(작업 4종) · AI 스텁을 컨테이너로 띄운다. 프로젝트 이름(`glp1-java-only`)과 볼륨이
`docker-compose.yml` 의 DB 와 따로다.

```bash
cd infra
docker compose -f docker-compose.java-only.yml up -d --build
# 처음 한 번: 공공 영양DB 시드 (Git Bash — PowerShell 은 < 를 지원하지 않는다)
docker compose -f docker-compose.java-only.yml exec -T db pg_restore -U glp1 -d glp1_dev --data-only --no-owner < seed/food_refs_20260828.dump
python smoke-java-only.py      # API 전체 흐름 · 사진 · 웹 · 큐 · 로그 확인. 어긋나면 종료 코드 1
```

- 확인: http://127.0.0.1:8000/health/ready · 평가용 웹 http://127.0.0.1:8000/web/ (`release` 이미지라 처음 빌드는 Flutter 때문에 오래 걸린다)
- 스키마는 api 가 기동할 때 Flyway 가 만든다. 마지막 Python BE 의 Alembic head 로 만든 기존 볼륨은 데이터를 둔 채 넘겨받는다.
- 그보다 옛 Alembic 버전의 볼륨은 api 가 기동을 거부한다. `down -v` 로 볼륨째 다시 만들거나(DB 데이터가 지워진다), [backend-java/README.md](../backend-java/README.md#마이그레이션) 를 따른다.
- 호스트 8000 이 쓰이고 있으면 `JAVA_ONLY_PORT` 를 바꾼다.
- `smoke-java-only.py` 는 AI 가 스텁일 때의 확인이다. 돌 때마다 DB 에 새 사용자가 생긴다.
- 내리기: `docker compose -f docker-compose.java-only.yml down` (데이터까지 지우려면 `down -v`)

### 실제 AI 로

`ai/.env` 에 LLM 키 · URL 을 채우고, AI 파일을 함께 `-f` 로 준다.

```powershell
$env:BE_AI_SERVICE_BASE_URL = "http://ai:8000"   # Git Bash: export BE_AI_SERVICE_BASE_URL=http://ai:8000
docker compose -f docker-compose.java-only.yml -f docker-compose.ai.yml up -d --build
```

`BE_AI_SERVICE_BASE_URL` 은 `up` 할 때마다 그 터미널에 있어야 한다. 빠지면 api · worker 가 기본값인
ai-stub 주소로 다시 만들어진다. 내릴 때도 같은 `-f` 묶음을 쓴다.

> `--remove-orphans` 는 `-f` 에 빠진 컨테이너를 지운다. 다만 이 구성을 예전(`migrate` 컨테이너가 있던 때)에 띄운
> 적이 있으면 한 번 붙여 지운다. 볼륨은 남는다.
> `ai` 컨테이너 이름(`glp1-ai`)은 하나라, 다른 프로젝트에 떠 있으면 먼저 내린다.

---

## 주소가 두 벌인 이유

**컨테이너 안에서 `localhost` 는 자기 자신이다.** 그래서 같은 서비스를 부르는 주소가 어디서 부르느냐에 따라 다르다.

| 대상 | 호스트(`bootRun` · venv)에서 | 컨테이너 안에서 |
|---|---|---|
| ai | `http://localhost:8002` | `http://ai:8000` |
| ai-stub | `http://localhost:8001` | `http://ai-stub:8000` |
| db | `localhost:5433` (`docker-compose.yml`) | `db:5432` |
| api 의 사진(`/media`) — AI 가 받아 가는 주소 | `http://127.0.0.1:8000/media` | `http://api:8000/media` |

호스트 쪽 값은 `backend-java/.env` 에, 컨테이너 쪽 값은 compose 의 `environment` 에 있다.

사진 주소는 **AI 쪽에서** 닿아야 한다. BE 를 `bootRun` 으로, AI 를 컨테이너로 띄우면 AI 에게 `127.0.0.1` 은
자기 자신이므로 `backend-java/.env` 의 `LOCAL_STORAGE_BASE_URL` 을 `http://host.docker.internal:8000/media` 로 바꾼다.

`ai` · `ai-stub` 은 컨테이너 안에서 8000 을 듣고 호스트 8002 · 8001 로 매핑된다. BE api 가 호스트 8000 을 쓰기 때문이다.

---

## 휴대폰에서 접속

전체 구성은 기본으로 이 PC(`127.0.0.1`)에서만 열린다. 실제 휴대폰에서 붙으려면 바인드 주소를 바꾼다.

```powershell
$env:JAVA_ONLY_BIND = "0.0.0.0"
docker compose -f docker-compose.java-only.yml up -d
```

> 🚨 공개 API 는 `X-User-Id` 헤더를 그대로 믿는다(인증이 아니다). **믿을 수 있는 네트워크에서만** 열고, 인터넷에 노출하지 않는다.

USB 로 연결한 기기는 바인드를 바꾸지 않고 `adb reverse tcp:8000 tcp:8000` 을 써도 된다.

---

## 큐 상태 보기

큐는 PostgreSQL 의 `task_queue` 테이블이다. 아래는 전체 구성 기준이고, `docker-compose.yml` 의 DB 라면
앞부분을 `docker exec -it glp1-db psql -U glp1 -d glp1_dev` 로 바꾼다.

```bash
docker compose -f docker-compose.java-only.yml exec db psql -U glp1 -d glp1_dev
```

```sql
-- 상태별 건수
SELECT status, count(*), min(created_at) AS oldest FROM task_queue GROUP BY status ORDER BY status;
-- 처리 중. expired 가 true 면 워커가 죽은 것이고 다음 claim 이 회수한다
SELECT type, attempts, lease_expires_at, lease_expires_at < now() AS expired FROM task_queue WHERE status = 'PROCESSING';
-- 격리된 작업
SELECT id, type, attempts, last_error FROM task_queue WHERE status = 'FAILED' ORDER BY updated_at DESC;
-- 원인을 고친 뒤 다시 넣기
UPDATE task_queue SET status = 'PENDING', attempts = 0, next_run_at = now() WHERE id = '…';
```

큐의 동작(lease · 재시도 · 격리)은 [backend-java/README.md](../backend-java/README.md#작업-큐) 에 있다.

---

## 배포

지금은 배포 구성이 없다. 예전 AWS 환경(EC2 1대 · Caddy · Blue/Green · SSM)은 더 쓸 수 없어, 새 AWS 환경을
구성할 때 다시 만든다. 옛 구성(compose · 배포 스크립트 · Caddy · GitHub Actions 워크플로)은
태그 `python-backend-final` 의 `infra/` · `.github/workflows/` 에 있다. 그 구성은 Python BE 기준이다.

배포를 다시 만들 때 지켜야 할 것:

- 실제 인증이 붙기 전까지 공개 API 를 공개 환경에 열지 않는다 ([backend-java/README.md](../backend-java/README.md#이-파트가-지켜야-하는-절대-규칙)).
- AWS 액세스 키를 서버 · 저장소에 두지 않는다.
- 비밀값은 저장소에 커밋하지 않는다.
