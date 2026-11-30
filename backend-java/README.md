# backend-java — BE (Java / Spring)

Python `backend/` 를 Java + Spring Boot 로 옮기는 중이다. 설계와 전환 순서는 팀 공유 설계 문서를 본다.
전환이 끝날 때까지 두 BE 가 **같은 DB** 를 쓰고, 엔드포인트 묶음별로 Caddy 경로를 넘긴다.

- 스택: Java 21 · Spring Boot · Spring Data JPA · PostgreSQL
- 지금 상태: **M1 (채점기)** — 트래픽을 받지 않는다. `/health` · `/health/ready` 와 Q/Q/S 채점기(라이브러리)만 있다.

## 이 파트가 지켜야 하는 절대 규칙

[backend/README.md](../backend/README.md) 「이 파트가 지켜야 하는 절대 규칙」이 정본이다. 그대로 지킨다. Java 에서 더하는 것:

1. **동작을 바꾸지 않는다.** 응답 JSON · 에러 코드 · status · 메시지 문구가 Python 과 같아야 한다.
2. **스키마는 Alembic(backend/) 소유.** Java 는 `ddl-auto=validate` 로 검사만 한다. 테이블을 바꾸려면 `backend/app/models/` + Alembic revision 을 먼저 하고, 같은 PR 에서 Java 엔티티를 맞춘다.
3. **레이어 규칙은 테스트가 강제한다** (`arch/LayerRulesTest`): `service.*` 끼리 참조 금지, `repository` 는 `service` 에서만, `@Transactional` 은 `service` 에만. 규칙이 패키지 기반이라 배치도 지켜야 한다.
   - Spring Data 리포지터리는 `com.dundunjigi.be.repository` 패키지 **아래에만** 둔다.
   - `com.dundunjigi.be.service` 바로 아래에는 아무것도 두지 않는다. 서비스는 모두 `service.<모듈>` 하위 패키지에 둔다. `service` 에 직접 놓인 클래스는 slice 규칙을 빠져나간다.
4. 사용자 식별은 `@CurrentUserId UUID` 파라미터로만 받는다(X-User-Id 이음새 — 인증이 아니다).

## 실행

```bash
# DB 와 스키마 (Python BE 와 같다 — 루트 README 「로컬 실행」)
cd infra && docker compose up -d && cd ../backend && alembic upgrade head && cd ../backend-java

cp .env.example .env
./gradlew bootRun          # http://127.0.0.1:8010/health  (Windows: .\gradlew.bat bootRun)
./gradlew test             # Docker 필요 — Testcontainers 가 Postgres 와 Alembic 이미지를 띄운다
```

컨테이너로: `cd infra && docker compose -f docker-compose.yml -f docker-compose.be-java.yml up -d --build`

첫 `./gradlew test` 는 Alembic 이미지(`backend/requirements.txt` 로 인라인 빌드)를 만드느라 수 분 걸린다. Windows 에서 Testcontainers 가
포트 매핑 오류로 죽으면 `$env:TESTCONTAINERS_RYUK_DISABLED = "true"` 를 준다.

## Q/Q/S 채점기

`domain/scoring/` — Python `backend/app/services/evaluation/` 의 `rule_engine.py` · `stage_profile.py` · 반올림 헬퍼를 옮긴 순수 함수다
(규칙 문서 `docs/be-qqs-scoring-rule.md`). 평가 서비스와 워커가 같이 쓰므로 `service` 가 아니라 `domain` 에 둔다.

- **수치는 Python `Decimal` 기본 컨텍스트와 같다** — 연산마다 `RuleEngine.MC`(28자리 · HALF_EVEN). `BigDecimal` 연산에 MathContext 를 빼먹으면 경계에서 1점이 갈린다.
- `PythonParityTest` 가 테스트 이미지에서 **Python 정본을 직접 돌려** 수천 개 사례를 대조한다. 공존 기간에 규칙을 바꾸면 Python · Java 를 같은 PR 에서 바꾼다 — 한쪽만 바꾸면 이 테스트가 깨진다.

## 엔티티 매핑 규칙

`domain/user/User.java` · `UserGoal.java` 가 본보기다.

| DB | Java |
|---|---|
| native ENUM | `@Enumerated(STRING)` + `@JdbcTypeCode(SqlTypes.NAMED_ENUM)` + `columnDefinition = "<타입 이름>"` |
| JSONB | `@JdbcTypeCode(SqlTypes.JSON)` + `columnDefinition = "jsonb"` |
| `created_at` / `updated_at` | `@CreationTimestamp(source = DB)` / `@UpdateTimestamp(source = DB)` — `updated_at` 은 DB 트리거가 아니다 |
| UUID PK | `@GeneratedValue(strategy = UUID)` |

## 환경변수

Python 과 같은 이름이다: `DB_URL` · `DB_USER` · `DB_PASSWORD` · `DB_ECHO` · `DB_POOL_SIZE` · `DB_MAX_OVERFLOW` · `APP_ENV` · `GIT_SHA` · `APP_VERSION`.
없거나 틀리면 부팅 시점에 실패한다. Hikari 풀 최대치는 `DB_POOL_SIZE + DB_MAX_OVERFLOW` 다.

## 메모리

운영 · 스테이징이 EC2 한 대를 쓴다. 로컬 compose 는 `mem_limit: 512m` + `-XX:MaxRAMPercentage=75` 로 띄운다.
측정값과 운영 반영 여부는 M0 측정 결과로 정한다.
