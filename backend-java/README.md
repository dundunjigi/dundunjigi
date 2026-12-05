# backend-java — BE (Java / Spring)

Python `backend/` 를 Java + Spring Boot 로 옮기는 중이다. 설계와 전환 순서는 팀 공유 설계 문서를 본다.
전환이 끝날 때까지 두 BE 가 **같은 DB** 를 쓰고, 엔드포인트 묶음별로 Caddy 경로를 넘긴다.

- 스택: Java 21 · Spring Boot · Spring Data JPA · PostgreSQL
- M3c에서 식사 상세 조회 · 삭제 · 확정 · 평가 · 피드백 · 포만감 체크인을 옮겼다. M4a에서 홈 · 대시보드 조회를 옮겼다. M4b에서 장기 피드백 조회 · 새로고침과 `feedback.long` 작업을 옮겼다. M5a에서 채팅 API(대화 만들기 · 메시지 보내기 · 조회)를 옮겼다. M5b에서 답변을 만드는 `chat.reply` 작업을 옮겼다. M6a에서 업로드 사진(`/media`)과 평가용 웹(`/web`) 서빙을 옮겼다. 스테이징 Caddy 는 `infra/caddy/java-routes` 에 적힌 경로를 Java 로 보내고, 운영 트래픽은 Python 이 받는다. [스테이징 배포 구성](../infra/README.md#java-be-공존)

| 엔드포인트 | 비고 |
|---|---|
| `POST /api/v1/users/profile` | 201. 사용자 + 첫 `user_states` 기록을 함께 만든다 |
| `GET` · `PATCH /api/v1/users/me` | `X-User-Id` 필요 |
| `POST /api/v1/user-states` | 201 |
| `GET /api/v1/user-states/latest` | `recorded_at` 이 가장 늦은 기록 |
| `GET /api/v1/nutrition/candidates` | 공공 DB 후보 검색(부분일치 → 퍼지). 쿼리는 Starlette 처럼 직접 읽는다(`core/web/PythonQuery`) — 같은 키는 마지막 값 |
| `POST /api/v1/medications` | 200. 등록 — 첫 행 / 같은 값이면 단계만 다시 판정 / 바뀌면 어제로 닫고 새 행. 같은 날 다시 바꾸면 409 |
| `PATCH /api/v1/medications/{recordId}` | 정정(UPDATE). 고친 행 이후 단계 · 모든 행 회차를 다시 계산한다 |
| `GET /api/v1/medications/current` | 매번 오늘(KST) 기준으로 단계를 다시 판정. 미등록은 409 `STAGE_NOT_SET` |
| `GET /api/v1/medications/dose-events` | 오래된 순. 기록이 없으면 빈 목록 |
| `POST /api/v1/meals` | 사진(multipart)은 202와 함께 분석을 큐에 넣는다. 고른 음식 또는 식사 건너뛰기(JSON)는 201 |
| `GET /api/v1/meals` | 최신순 목록. 다음 페이지는 응답의 `nextCursor` 를 `cursor` 로 보낸다 |
| `GET /api/v1/meals/calendar` | `month=YYYY-MM` 에 해당하는 KST 날짜별 요약 |
| `POST /api/v1/meals/{mealId}/items` | 201. 음식 항목 추가 |
| `PATCH /api/v1/meals/{mealId}/items` | 200. 항목 1~50개의 표시명 · 양 · 단위를 고친다 |
| `DELETE /api/v1/meals/{mealId}/items/{itemId}` | 200. 마지막 항목도 지울 수 있다 |
| `PUT /api/v1/meals/{mealId}/items/{itemId}/nutrition` | 200. 공공 DB 후보를 연결하거나 영양정보를 직접 입력한다 |
| `GET` · `DELETE /api/v1/meals/{mealId}` | 200. 상태별 상세 조회 · 소유자 soft delete |
| `POST /api/v1/meals/{mealId}/confirm` | 200. Q/Q/S 점수를 저장하고 피드백 작업을 등록한다 |
| `GET /api/v1/meals/{mealId}/evaluation` | 저장된 평가를 읽는다. 확정 전에는 409 |
| `GET /api/v1/meals/{mealId}/feedback` | 단기 피드백과 현재 작업 상태를 읽는다 |
| `PUT /api/v1/meals/{mealId}/feedback/suggestions` | 제안의 음식을 교체한다 |
| `POST /api/v1/meals/{mealId}/feedback/retry` | 단기 피드백 작업을 재등록한다 |
| `POST /api/v1/meals/{mealId}/satiety-checkins` | 식후 경과 시간별 포만감을 저장한다 |
| `GET /api/v1/home` | 투약 카드(미등록이면 `null`) · 위 게이지 · 오늘(KST)의 식사 |
| `GET /api/v1/dashboard` | `period=7d\|28d\|all`. 날짜 · 끼니 · 월별 평균, 체중, 단계 변경. 사용자 존재는 확인하지 않는다 |
| `GET /api/v1/insights/long-term` | `period=7d\|28d\|all`(기본 `7d`). 저장된 장기 피드백, 생성 상태(`feedbackStatus`), 낡음 사유(`staleReason`). 사용자 존재는 확인하지 않는다 |
| `POST /api/v1/insights/long-term/refresh` | 202. 본문 `period` 로 `feedback.long` 작업을 등록한다. 같은 기간의 최근 작업이 대기 · 처리 중이면 새로 넣지 않는다. 모르는 본문 필드는 무시한다 |
| `POST /api/v1/chat/conversations` | 201. 열린 대화를 닫고 새 대화를 연다. 본문 `mealId` 는 생략할 수 있다 |
| `POST /api/v1/chat/conversations/{id}/messages` | 202. 질문을 저장하고 `chat.reply` 작업을 등록한다. 답변 생성 중이면 409, 120초가 지난 답변은 `FAILED` 로 닫고 받는다 |
| `GET /api/v1/chat/conversations/latest` | 열린 대화. 없으면 `data: null`. `SAFE` 가 아닌 AI 답을 비우는 것과 마지막 답이 `BLOCKED` 일 때의 `MEDICAL_QUESTION_DETECTED` 는 `{id}` 조회와 같다 |
| `GET /api/v1/chat/conversations/{id}` | 대화와 메시지(닫힌 대화 포함). `SAFE` 가 아닌 AI 답은 비우고, 마지막 답이 `BLOCKED` 면 `MEDICAL_QUESTION_DETECTED` |
| `/health` · `/health/ready` | Caddy 는 `/health` 를 계속 Python 으로 보낸다 |

항목 편집 후에는 식사가 `ANALYZING`, `isRecalculation=true` 로 돌아간다.

식사 확정 경로는 순수 Q/Q/S 채점기(`domain/scoring/`)를 사용한다.
투약 단계 판정(`domain/medication/MedicationRules`)도 순수 함수라 `domain` 에 둔다. 용량은 `BigDecimal.compareTo` 로만 비교한다(Python `Decimal` 의 `==` 는 자릿수를 보지 않는다).

## 워커 실행

HTTP 서버 대신 작업 큐를 도는 프로필이다.

```bash
SPRING_PROFILES_ACTIVE=worker JAVA_TASK_TYPES=meal.analyze ./gradlew bootRun
# 컨테이너: cd infra && JAVA_TASK_TYPES=meal.analyze docker compose -f docker-compose.yml -f docker-compose.be.yml -f docker-compose.ai-stub.yml -f docker-compose.be-java.yml --profile java-worker up -d --build
```

- `JAVA_TASK_TYPES` — Java 워커가 맡을 작업 타입(쉼표 구분). Python 워커는 이 타입을 claim 하지 않는다. 비면 Java 워커는 일을 안 한다. Java 가 없는 환경에서 값이 있으면 배포 · 롤백이 중단된다.
- 기동 검사(Python 과 같은 식): `1 ≤ threads ≤ pool+overflow`, `lease > timeout`. 어긋나면 부팅 시점에 실패한다.
- 하트비트로 lease 를 연장한다. SIGTERM 이면 진행 중인 작업을 끝낸 뒤 종료한다(release 하지 않음).
- 사진 등록 시 API 가 식사와 분석 작업을 같은 트랜잭션에 저장한다. 워커는 큐에서 작업을 가져와 AI 를 호출하고 분석 결과와 작업 완료를 함께 커밋한다.
- `JAVA_TASK_TYPES=meal.analyze,feedback.meal,feedback.long,chat.reply`으로 사진 분석, 단기 피드백, 장기 피드백, 채팅 답변을 모두 Java 워커에 맡긴다. 식사 피드백 작업은 확정 시점의 평가를 기준으로 처리하고, 응답을 저장하기 전에 식사와 평가가 바뀌었는지 확인한다. 장기 피드백 작업은 세 축 점수가 모두 있는 날이 3일 미만이면 AI 를 부르지 않고 같은 기간(유형 · 시작일)의 저장된 피드백을 지운다. 채팅 답변 작업은 AI 가 실패하면 재시도하지 않고 답변을 `FAILED` 로 닫는다(FE 는 30초만 기다린다).

## 식사 사진 저장소

- `STORAGE_TYPE=local` (기본값)이면 Java API 가 `LOCAL_STORAGE_DIR` (기본 `var/media`)에 사진을 쓴다. Compose 에서는 Python API 와 `media` 볼륨을 공유한다. 앱에는 `/media/meals/…` 경로를 주고, AI 에는 `LOCAL_STORAGE_BASE_URL` 에 키를 붙인 주소를 준다. Java API 도 `/media` 를 내려준다(local 일 때만). 지금의 공존 Compose · Caddy 구성에서는 Python API 가 받는다.
- `STORAGE_TYPE=s3` 이면 API 와 워커에 같은 `S3_BUCKET` 을 설정한다. API 가 사진을 업로드하고 API · 워커는 조회할 때 서명한 URL 을 발급한다.
- `/media` 의 webp 는 Python 이미지(python:3.12-slim)의 `mimetypes` 에 맞춰 일부러 `application/octet-stream` 으로 낸다. M6b 에서 AI 담당과 다시 정한다.
- 업로드는 JPEG · PNG · WebP, 사진 한 장당 10 MiB까지 받는다. 파일을 저장한 뒤 DB 트랜잭션을 시작하므로 DB 쓰기에 실패하면 저장소에 파일이 남을 수 있다.

## 평가용 웹

`app.web-dir`(기본 `web`, 이미지에서는 `/srv/web`) 폴더가 있을 때만 `/web/` 으로 내려준다. 파일 응답(304 포함)에 `Cache-Control: no-cache` 를 붙이고 ETag 로 재검증한다. 웹 빌드는 `Dockerfile` 의 `release` 단계에만 들어간다.

## 이 파트가 지켜야 하는 절대 규칙

[backend/README.md](../backend/README.md) 「이 파트가 지켜야 하는 절대 규칙」이 정본이다. 그대로 지킨다. Java 에서 더하는 것:

1. **동작을 바꾸지 않는다.** 응답 JSON · 에러 코드 · status · 메시지 문구가 Python 과 같아야 한다.
2. **스키마는 Flyway(`src/main/resources/db/migration/`) 소유.** Java 는 `ddl-auto=validate` 로 검사만 하고 Hibernate 로 DDL 을 만들지 않는다. 적용된 파일은 고치지 않고 `V<번호>__<설명>.sql` 을 새로 더한 뒤 같은 PR 에서 엔티티를 맞춘다. **`backend/` 를 지우기 전(M6b-3)까지는 스키마를 바꾸지 않는다** — 꼭 바꿔야 하면 Alembic revision 과 Flyway 파일을 함께 넣고 `SchemaParityTest` 를 통과시킨다. 이때 `FlywayConfig` 의 `ALEMBIC_HEAD` · `BASELINE_VERSION`(V1 넘겨받기 규칙)도 함께 검토한다. `ALEMBIC_HEAD` 는 넘겨받기가 받아들이는 Alembic 버전과 같아야 한다.
3. **레이어 규칙은 테스트가 강제한다** (`arch/LayerRulesTest`): `service.*` 끼리 참조 금지, `repository` 는 `service` 에서만, `@Transactional` 은 `service` 에만. 규칙이 패키지 기반이라 배치도 지켜야 한다.
   - Spring Data 리포지터리는 `com.dundunjigi.be.repository` 패키지 **아래에만** 둔다.
   - `com.dundunjigi.be.service` 바로 아래에는 아무것도 두지 않는다. 서비스는 모두 `service.<모듈>` 하위 패키지에 둔다. `service` 에 직접 놓인 클래스는 slice 규칙을 빠져나간다.
4. 사용자 식별은 `@CurrentUserId UUID` 로 받는다. `POST /api/v1/meals` 는 Python 과 같은 오류 순서를 지키기 위해 본문 검증 후 `CurrentUserIds.resolve` 로 헤더를 읽는다. 두 경로 모두 `X-User-Id` 이음새를 쓴다.

## 실행

```bash
# DB 는 Python BE 와 같이 쓴다(루트 README 「로컬 실행」). 같이 쓰는 DB 의 스키마는 alembic upgrade head 로 먼저 만든다
# — Java 가 빈 DB 에 먼저 만들면 Alembic 이 실패한다 (아래 「마이그레이션」)
cd infra && docker compose up -d && cd ../backend && alembic upgrade head && cd ../backend-java

cp .env.example .env
SPRING_FLYWAY_ENABLED=false ./gradlew bootRun    # http://127.0.0.1:8010/health
# Windows PowerShell: $env:SPRING_FLYWAY_ENABLED = "false"; .\gradlew.bat bootRun
#   이 창에서 테스트를 돌리기 전에는 지운다: Remove-Item Env:SPRING_FLYWAY_ENABLED
./gradlew test             # Docker 필요
```

공유 DB 에서는 Flyway 를 끈다 — 켠 채 띄우면 Alembic DB 를 넘겨받아 `flyway_schema_history` 테이블을 만들고, Python 쪽 `alembic check` 와 어긋난다. 셸 환경변수로 준다(`.env` 에 대문자 이름으로 적어도 적용되지 않는다).
이미 켠 채 띄웠다면 그 테이블만 지운다: `docker exec glp1-db psql -U glp1 -d glp1_dev -c "DROP TABLE public.flyway_schema_history;"` (`alembic_version` 이 있는 DB 에서만. Java 가 빈 DB 에 스키마를 만든 경우는 DB 를 비우고 다시 시작한다).
Flyway 를 켜 두는 것은 Java 혼자 쓰는 DB 다([Java 단독 확인](../infra/README.md#java-단독-확인)).

컨테이너로: `cd infra && docker compose -f docker-compose.yml -f docker-compose.be-java.yml up -d --build` (이 구성은 Flyway 를 끄므로 스키마가 먼저 있어야 한다)

Testcontainers 가 Postgres 를 띄우고 Flyway 로 스키마를 만든다. `SchemaParityTest` 하나만 Python 이미지(`backend/requirements.txt` 로 인라인 빌드)를 만들어 Alembic 스키마와 비교한다 — 첫 실행은 수 분 걸린다.
Windows 에서 Testcontainers 가 포트 매핑 오류로 죽으면 `$env:TESTCONTAINERS_RYUK_DISABLED = "true"` 를 준다.

### 마이그레이션

api 가 기동할 때 적용한다(worker 는 하지 않는다). `SPRING_FLYWAY_ENABLED=false` 로 끈다.

| 기동할 때의 DB (`public` 스키마) | 동작 |
|---|---|
| 비어 있다 | V1 부터 적용 |
| Flyway 기록이 있다 | 새 파일만 적용 |
| Alembic `3a9c7e5b2d41` | 데이터를 두고 버전 1 로 표시한 뒤 새 파일 적용 |
| 다른 Alembic 버전 · 정체를 알 수 없는 테이블 · 타입 · 함수 | 기동 실패 |

## Q/Q/S 채점기

`domain/scoring/` — Python `backend/app/services/evaluation/` 의 `rule_engine.py` · `stage_profile.py` · 반올림 헬퍼를 옮긴 순수 함수다
(규칙 문서 `docs/be-qqs-scoring-rule.md`). 평가 서비스와 워커가 같이 쓰므로 `service` 가 아니라 `domain` 에 둔다.

- **수치는 Python `Decimal` 기본 컨텍스트와 같다** — 연산마다 `RuleEngine.MC`(28자리 · HALF_EVEN). `BigDecimal` 연산에 MathContext 를 빼먹으면 경계에서 1점이 갈린다.
- `PythonParityTest` 가 수천 개 사례를 **녹화한 Python 채점기의 결과**와 대조한다. 공존 기간에 규칙을 바꾸면 Python · Java 를 같은 PR 에서 바꾼다 — 녹화는 `backend/` 의 변경을 따라가지 않으므로 계산 표(`recordings/domain.scoring.PythonParityTest.json`)도 손으로 고친다 ([녹화 재생](#녹화-재생)).

## 엔티티 매핑 규칙

`domain/user/User.java` · `UserGoal.java` 가 본보기다.

| DB | Java |
|---|---|
| native ENUM | `@Enumerated(STRING)` + `@JdbcTypeCode(SqlTypes.NAMED_ENUM)` + `columnDefinition = "<타입 이름>"` |
| JSONB | `@JdbcTypeCode(SqlTypes.JSON)` + `columnDefinition = "jsonb"` |
| `created_at` / `updated_at` | `@CreationTimestamp(source = DB)` / `@UpdateTimestamp(source = DB)` — `updated_at` 은 DB 트리거가 아니다 |
| UUID PK | `@GeneratedValue(strategy = UUID)` |

## JSON 계약

Python(FastAPI · pydantic v2)이 받고 내는 JSON 과 같아야 한다. 그래서 Jackson 기본값을 몇 군데 바꿨다.

- **모르는 필드는 422.** Python 요청 스키마가 `extra="forbid"` 라서다 (`application.yml` 의 `fail-on-unknown-properties`).
- **문자열 필드에 숫자 · 불리언을 넣으면 422.** pydantic `str` 은 강제 변환하지 않는다 (`core/config/JsonConfig`).
- **열거형은 상수 이름과 정확히 같은 문자열만** 받는다 (`StrictEnumDeserializer`) — 대소문자 · 공백 변형을 받지 않는다.
- **정수 필드는 `accept-float-as-int: false`** — `2.5` 는 422. 다만 pydantic lax 모드가 받는 `3.0` · `"3"` · `" 3 "` 은 받아야 하는 필드가 있어
  그런 곳은 노드로 받아 직접 읽는다 (`PydanticInt`, `RecordedAtParser`). 규칙은 계약 비교 테스트로 Python 과 맞춘 것이다.
- **쿼리 파라미터 정수는 `core/validation/PydanticIntString`** — pydantic lax 규칙(`" 5"` · `"+5"` · `"5.0"` · `"1_0"` 받음, `"5."` · `"1e1"` · `"1__0"` 거부).
  쿼리 검증(422)은 `X-User-Id`(401) 다음이다 — FastAPI 는 의존성을 먼저 푼다. 그래서 `@RequestParam` 대신 컨트롤러 본문에서 읽는다.
- **시각 문자열은 `core/time/PythonTime` 으로 만든다.** KST 로 바꾼 `isoformat()` 과 글자까지 같다 — 마이크로초가 0 이면 생략, 아니면 6자리.
- **JSON 문법 오류는 `X-User-Id` 검사보다 먼저 422 로 나간다.** FastAPI 는 문법 → 의존성(헤더) → 본문 검증 순인데 Spring 은 인자 순서대로 풀기 때문에
  `core/web/JsonBodyFilter` 가 `/api/**` 의 본문을 미리 읽어 문법만 먼저 본다. 미리 읽는 본문은 1 MiB 까지고, 넘으면 이 선검사만 건너뛴다.
- **투약 요청 본문은 노드로 받아 직접 읽는다** (`service/medication/*Request.from`). `CamelModel` 이 `populate_by_name=True` 라 Python 은
  `doseMg` · `dose_mg` 를 둘 다 받고, 한 필드를 두 이름으로 함께 보내면 422 다. 값은 `core/validation` 의 `PydanticDecimal`(f64 로 읽는 JSON 실수 ·
  밑줄을 지우는 문자열) · `PydanticDate`(날짜 · 0시 정각 datetime · Unix 시각) · `PydanticInt` · `PydanticUuidString`(경로 id) 로 읽는다.
  ⚠️ users · user-states 요청은 아직 Jackson 바인딩이라 snake_case 키를 422 로 거부한다 — Python 은 받는 것으로 보인다(로컬 pydantic 으로만 확인, 계약 비교 미작성 · 미처리).

### 알려진 의도된 차이

| 항목 | Python | Java |
|---|---|---|
| 끝에 `/` 가 붙은 경로 (`/api/v1/users/me/`) | 307 리다이렉트 | 404 — 옮기지 않았다. 그래서 Caddy 는 `java-routes` 에 **정확한 경로**만 적고, 이런 변형은 Python 이 받는다 |
| `recordedAt` 이 UTC 기준 1년 이전 (`0001-01-01T00:00:00+09:00`) | 500 (`astimezone` OverflowError) | 422 — 처리되지 않은 오류를 따라 하지 않는다 |
| 쿼리 문자열에 인코딩하지 않은 `{ } \| ^ " < > \` · 백틱 | uvicorn 이 그대로 넘겨 Python 이 처리한다 | Spring 에 닿기 전에 Tomcat 이 400(자체 HTML)으로 끊는다. 클라이언트(Flutter `Uri`)는 늘 인코딩해 보내므로 옮기지 않았다. 쿼리의 인코딩하지 않은 비 ASCII 바이트는 확인하지 않았다(JDK 클라이언트로 보낼 수 없다) |
| 끝에 `/` 가 붙은 `/api/v1/medications/…/` | 307 리다이렉트 | 404 — `java-routes` 가 PATCH 의 id 때문에 `/api/v1/medications/*` 와일드카드라 Java 가 받는다. FE 는 끝 `/` 를 보내지 않는다 |
| `injectionCount` 가 int 범위 밖 (`2147483648`) | 500 (INTEGER 컬럼 오류) | 422 — 처리되지 않은 오류를 따라 하지 않는다 (`MedicationsContractTest`) |
| 투약 본문에서 한 필드를 두 이름으로 함께 (`{"doseMg":0.5,"dose_mg":1}`) | **pydantic 버전에 따라 다르다** — 테스트 이미지(requirements.txt 에 pydantic 미고정, 빌드 때 최신)는 422, 로컬 pydantic 2.13.5 는 별칭 값을 쓰고 200 | 422 — 녹화한 Python(테스트 이미지)의 답에 맞췄다. 운영 Python 이미지가 다른 버전으로 빌드되면 갈릴 수 있다 |
| AI 응답에 `NaN` · `Infinity` 리터럴 | `json` 이 받아 들인다 | Jackson 이 거부해 재시도 가능한 실패(`AiUnavailableException`)가 된다. 실제 AI(FastAPI, `allow_nan=False`)는 보내지 않는다 |
| `POST /api/v1/chat/conversations` 에 형식이 깨진 `Content-Type` — `garbage` · `application` · `application/json; foo` 에 빈 본문, `application/json; foo` 에 `{}` | 201 | 422 — 맞추려면 공통 Content-Type 처리를 바꿔야 한다. 정상 클라이언트는 이런 헤더를 보내지 않는다 |
| `chat.reply` 의 AI 호출 실패 때 `task_queue.result.reason` | `AI_ERROR:<Python 예외 이름>` | `AI_ERROR:<Java 예외 이름>` — 내부 기록만 다르고 답변 · 작업 상태는 같다 |
| `/chat` 응답이 객체가 아닌 JSON(배열 · 숫자 등) | reason `BAD_RESPONSE` | AI 클라이언트 오류가 되어 reason `AI_ERROR:AiUnavailableException`. 답변 `FAILED` · 작업 `DONE` 은 같다 |
| `/media` (끝 `/` 없음) | 307 → `/media/` (그 뒤 404) | 404 — 앱 · AI 는 파일 URL 만 쓴다 (`MediaContractTest`) |
| `/media/**` 의 만족할 수 없는 · 형식이 깨진 `Range` | 416 빈 본문 · 400 `Malformed range header.` | 둘 다 416 `{ success, data, error }` — 클라이언트는 `Range` 를 보내지 않는다. 정상 범위의 206 은 같다(여러 구간의 boundary 값만 다르다) |
| `/media/**` 의 업로드가 만들지 않는 확장자 `.heic` · `.heif` · `.txt` | `image/heic` · `image/heif` · `text/plain; charset=utf-8` | `application/octet-stream` · `application/octet-stream` · `text/plain` — 업로드는 jpg · png · webp 만 만든다 |
| `/media/**` 의 없는 파일에 `HEAD` | 404 에 `content-length` 를 보낸다 | 404 에 `content-length` 가 없다 |
| `/media/**` 의 `ETag` 값 | 수정 시각 · 크기의 해시 | 수정 시각 · 크기 — 값은 맞추지 않는다. 전환 직후 한 번 다시 받는다 |
| `/web` 에 `GET` · `HEAD` 가 아닌 메서드 | 307 → `/web/` | 405 — 브라우저는 `GET` 만 보낸다. `/web/` 아래는 둘 다 405 (`WebContractTest`) |
| `/web/<하위 폴더>` 에 `index.html` 이 있을 때 · 빌드에 `404.html` 이 있을 때 | 폴더의 `index.html`(끝 `/` 없으면 307) · 없는 파일에 `404.html` 본문 | 둘 다 404 — 폴더는 내주지 않는다. Flutter 웹 빌드에는 두 파일이 없다 |
| `/web/**` 의 글꼴(`.otf` · `.ttf`) `Content-Type` | `application/octet-stream` | `font/otf` · `font/ttf` — 브라우저의 글꼴 로딩에는 영향이 없다 |
| `/web/**` 의 `ETag` 값 | 수정 시각 · 크기의 해시 | 수정 시각 · 크기 — 값은 맞추지 않는다 |

## 계약 비교 테스트

같은 요청에 대한 Java API 의 답이 녹화해 둔 Python API 의 답과 status · 본문에서 계약상 같은지 본다.
위치: `src/test/java/com/dundunjigi/be/contract/`. Python 은 필요 없고 Postgres 용 Docker 만 있으면 된다.

**시나리오 쓰기** — `ContractTest` 를 상속하고 `both` 로 보내 비교한다. 다르면 어느 쪽 값이 어떻게 다른지 담아 실패한다.

```java
class UsersContractTest extends ContractTest {
    static final Map<String, String> JSON_CT = Map.of("Content-Type", "application/json");

    @Test
    void get_me() {
        Vars v = new Vars();
        // 실행마다 다른 값(사용자 id)은 capture 로 꺼내 {user} 자리에 넣는다
        both("POST", "/api/v1/users/profile", JSON_CT, PROFILE, v).capture(v, "user", "/data/userId");
        both("GET", "/api/v1/users/me", Map.of("X-User-Id", "{user}"), null, v);
    }
}
```

- `both(method, path, headers, body, vars)` — 경로 · 헤더 값 · 본문의 `{이름}` 을 `Vars` 의 Java 값으로 치환해 보낸다. 녹화한 Python 의 답만 볼 때는 `python(...)`, Java 에만 보낼 때는 `java(...)`.
- `Vars.put(name, pythonValue, javaValue)` 로 직접 넣을 수도 있다. Python 값은 녹화한 응답에 대한 단언에만 쓴다.
- **`Content-Type` 은 직접 적는다.** 헤더는 준 그대로 보낸다 — 없는 경우 자체가 비교 대상이다.
- **비교 규칙(`JsonShape`)**: 객체는 키 집합이 같아야 하고(null 값 키가 빠져도 차이), 숫자는 값으로(`70.0` == `70`), UUID · ISO 시각 문자열은 **형식만** 본다.
  그래서 id · 시각이 정말 그 값이어야 하는 곳은 따로 단언한다. 형식 비교는 이걸 못 잡는다.
- **녹화한 Python 의 답과 다르면 Java 를 고친다.** 의도해서 다르게 두는 것은 위 「알려진 의도된 차이」에 적고, 그 사례는 `both` 대신 양쪽을 따로 단언한다.
- **요청마다 새 HTTP 연결을 쓴다.** 서버가 오류 뒤에 닫은 연결을 풀에 두고 재사용하면 다음 POST 가 닫힌 소켓으로 나가 깨진다(JDK 는 POST 를 재시도하지 않는다).
  `ContractTest.send` 를 건드릴 때 이 동작을 유지한다.
- 비교 규칙 자체의 검증은 `JsonShapeTest` 에 있다.

### 녹화 재생

계약(`contract/`)과 `…ParityTest` 는 Python 이 냈던 답(`src/test/resources/recordings/`)과 비교한다. 녹화는 Python BE 를 지우기 전에 한 번 만들었고 다시 만들 수 없다.

- 동작을 일부러 바꿨으면 `./gradlew test -Precordings=update --tests '<클래스>'` 로 API 응답 · DB 행 · 워커 결과를 Java 의 현재 값으로 바꾸고 `git diff` 로 검토한다. 계산 표(채점 · 문자열 · 날짜 · 커서 · 끼니 편집)는 바뀌지 않는다 — 파일을 손으로 고친다. 계산 표의 녹화 입력은 사례 묶음(payload)의 sha256 이라, 사례를 더하거나 바꾸면 답(`output`)과 함께 `input.sha256` 도 고친다 (현재 값은 실패 메시지의 `지금:` 줄에 나온다). `python(...)` 으로 읽는 의도된 차이의 답과 워커 비교의 사례 수(`python answered`)도 바뀌지 않는다.
- 녹화에 없는 요청 · 달라진 입력은 실패한다.
- 테스트 메서드나 클래스의 이름을 바꾸거나 옮기면 녹화의 키(`[method:…]` 등)나 파일 이름(`<com.dundunjigi.be. 를 뺀 패키지>.<클래스>.json`)을 손으로 바꾼다. **이때 update 를 쓰지 않는다** — Python 의 답이 Java 의 답으로 바뀌어 되돌릴 수 없고 옛 키는 남는다.
- 새 계약 사례를 update 로 녹화한 것은 Java 의 스냅숏이지 Python 의 답이 아니다.
- CI(`CI=true`)에서는 update 가 실패한다.
- 재생 때 앱의 `Clock` 은 녹화 시각에 맞춰진다. 새 테스트 데이터의 "지금"은 `Recordings.todayKst()` · `sqlNow()` 를 쓴다.
- `@BeforeAll` 에서 데이터를 심는 클래스는 테스트 하나만 골라 갱신하지 말고 클래스를 통째로 갱신한다.

## BE ↔ AI 기준값

`contract/be-rules.json` 은 AI 가 사본으로 들고 있는 BE 기준(채점 규칙 버전 · 단계별 기준 · 환산 단위 · 카드 이름 길이 · 평가용 투약 정보)이다.
`BeRulesFileTest` 가 파일과 Java 코드를, `ai/` 의 테스트가 파일과 AI 사본을 비교한다.

바꾸는 순서: ① Java 코드 → ② 이 파일 → ③ AI 사본(`ai/` — AI 담당과 맞춘다). 소수는 문자열로 적는다.

## 테스트 · 개발 팁

- `com.dundunjigi.be` 아래의 **테스트 픽스처도 컴포넌트 스캔 대상**이다. 테스트용 Spring Data 리포지터리를 두면 진짜 빈으로 등록되므로 `@NoRepositoryBean` 을 붙인다
  (`archfixture/misplaced/MisplacedRepository` 가 본보기 — `LayerRulesTest` 가 일부러 잘못 둔 클래스다).
- 메모리가 빠듯한 PC 에서는 Gradle 데몬을 끄고 JVM 힙을 줄여 돌린다: `./gradlew test --no-daemon -Dorg.gradle.jvmargs=-Xmx384m` (Windows 에서 `TESTCONTAINERS_RYUK_DISABLED=true` 와 함께).
  JVM 이 "insufficient memory" 로 못 뜨면 `./gradlew --stop` 후 다시 한다. Gradle 은 한 번에 하나만 돌린다.

## 환경변수

Python 과 같은 이름이다: `DB_URL` · `DB_USER` · `DB_PASSWORD` · `DB_ECHO` · `DB_POOL_SIZE` · `DB_MAX_OVERFLOW` · `APP_ENV` · `GIT_SHA` · `APP_VERSION`.
없거나 틀리면 부팅 시점에 실패한다. Hikari 풀 최대치는 `DB_POOL_SIZE + DB_MAX_OVERFLOW` 다.

## 메모리

운영 · 스테이징이 EC2 한 대를 쓴다. 로컬 compose 는 `mem_limit: 512m` + `-XX:MaxRAMPercentage=75` 로 띄운다.
측정값과 운영 반영 여부는 M0 측정 결과로 정한다.
