# 든든지기
GLP-1 투약 단계별 식사 평가 · 코칭 서비스

> 카카오테크 캠퍼스 4기 2단계 팀 프로젝트(충남대 5팀)에서 출발해, 일부 팀원이 이어서 고도화하고 있습니다.
> 원본 저장소와 기여자: [kakaotechcampus-4/ktc4-chungnam-5](https://github.com/kakaotechcampus-4/ktc4-chungnam-5) · [Contributors](https://github.com/kakaotechcampus-4/ktc4-chungnam-5/graphs/contributors)

<p align="center">
  <a href="https://kakaotechcampus-4.github.io/ktc4-chungnam-5/project/">
    <img src="docs/assets/readme-hero.png" alt="든든지기 — GLP-1 투약자를 위한 투약 단계별 식사 평가 및 코칭 서비스" width="860">
  </a>
</p>

<p align="center">
  <a href="https://kakaotechcampus-4.github.io/ktc4-chungnam-5/project/"><b>👉 테크스펙 · 협업문서 페이지 바로 가기</b></a>
  <br>
</p>

## 문서

- [테크스펙 + 협업문서](https://kakaotechcampus-4.github.io/ktc4-chungnam-5/project/)
  - 테크스펙: 요구사항 · 아키텍처 설계 · 인터페이스 명세 · 리스크 · 테스트 전략
  - 협업문서: 그라운드 룰 · 브랜치 전략 · 코딩 컨벤션 · 코드 리뷰 기록

## 프로젝트 소개

GLP-1 계열 약을 쓰는 사용자가 매 끼니 식사 사진을 올리면, AI 가 음식을 인식하고
**Q/Q/S(Quality · Quantity · Satiety) 점수**와 피드백을 돌려주는 Android 앱 서비스다.
점수는 투약 단계(`PRE_DOSE` · `INITIAL` · `TITRATION` · `MAINTENANCE`)별 기준선과
사용자의 평소 한 끼(baseline)를 기준으로 매긴다. 의료 판단(증량·감량·단약)은 하지 않는다.

---

## 저장소 구성

| 디렉터리 | 내용 | 스택 | 자세한 문서 |
|---|---|---|---|
| [`frontend/`](frontend/) | 사용자 앱 (Android 우선). 평가용 웹 빌드도 여기서 나온다 | Flutter 3.44 | [frontend/README.md](frontend/README.md) |
| [`backend-java/`](backend-java/) | 공개 API · 비동기 워커 · Q/Q/S 채점 | Java 21 · Spring Boot · Flyway · PostgreSQL | [backend-java/README.md](backend-java/README.md) |
| [`ai/`](ai/) | 음식 인식 · 피드백 생성 · 챗봇 코치 (LLM 호출) | Python 3.12 · FastAPI | [ai/README.md](ai/README.md) |
| [`ai-stub/`](ai-stub/) | LLM 키 없이 쓰는 AI 대역. BE ↔ AI 계약 | Python 3.12 · FastAPI | |
| [`infra/`](infra/) | 로컬 Docker Compose · 영양DB 시드 | Docker Compose | [infra/README.md](infra/README.md) |
| [`docs/`](docs/) | 설계 문서 (Q/Q/S 채점 규칙 등) | | |
| [`.github/workflows/`](.github/workflows/) | CI (BE · AI 테스트) | GitHub Actions | |

> BE 는 Python/FastAPI 에서 Java/Spring 으로 옮겼다. 마지막 Python BE 와 옛 배포 구성은 태그 `python-backend-final` 에 있다.

## 로컬 실행

### 준비물

| 도구 | 버전 | 용도 |
|---|---|---|
| Docker Desktop (Compose v2) | 최신 | DB · AI · BE 컨테이너 |
| JDK | 21 | BE 를 `bootRun` · 테스트할 때 |
| Python | 3.12 | ai 를 venv 로 띄울 때 · `infra/smoke-java-only.py` |
| Flutter SDK | 3.44.x (`backend-java/Dockerfile` 의 `FLUTTER_VERSION` 과 같게) | 앱 실행 · 빌드 |
| Node.js | 18 이상 | FE mock 서버 (`frontend/mock`) — 서버 없이 화면만 볼 때 |

AI 서버는 실제 LLM 을 부른다. `LLM_API_KEY` · `LLM_VISION_URL` · `LLM_REASONING_URL` · `LLM_COACH_URL`
값은 팀 비밀 채널에서 받아 `ai/.env` 에만 넣는다 (커밋 금지). 키가 없으면 AI 서버가 부팅 검증에서 멈춘다.
BE 는 기본으로 AI 스텁(고정 응답)에 붙으므로 키 없이도 전체 흐름을 볼 수 있다.

### 포트

| 서비스 | 호스트 포트 | 비고 |
|---|---|---|
| BE api | 8000 | 상태 확인: http://127.0.0.1:8000/health/ready |
| ai | 8002 | 컨테이너 안에서는 `ai:8000` |
| ai-stub | 8001 | `bootRun` 개발 때 |
| PostgreSQL | 5433 | `bootRun` 개발용 DB. 컨테이너 안에서는 `db:5432` |
| FE mock 서버 | 4010 | `APP_PHASE=local` 이 붙는 곳 |

### 1. 전부 Docker 로 띄우기

DB · api · worker · AI 스텁을 모두 컨테이너로 띄운다. 가장 간단한 방법이다.

```bash
cd infra
docker compose -f docker-compose.java-only.yml up -d --build
# 처음 한 번: 공공 영양DB 시드 (약 28만 건). Git Bash — PowerShell 은 < 를 지원하지 않는다
docker compose -f docker-compose.java-only.yml exec -T db pg_restore -U glp1 -d glp1_dev --data-only --no-owner < seed/food_refs_20260828.dump
```

스키마는 api 가 뜰 때 Flyway 가 만든다. 실제 AI 로 붙이기 · 확인 스크립트 · 휴대폰 접속은
[infra/README.md](infra/README.md#전체-띄우기) 를 본다.

### 2. BE 를 `bootRun` 으로 띄우기 (BE 개발용)

DB 와 AI 스텁만 컨테이너로 띄우고 api · worker 는 호스트에서 돌린다 — [backend-java/README.md](backend-java/README.md#실행).

### 3. AI 서버를 venv 로 띄우기 (AI 개발용)

```bash
cd ai
python -m venv .venv && source .venv/bin/activate   # Windows: .venv\Scripts\activate
pip install -r requirements.txt
cp .env.example .env                                  # LLM 키 · URL 을 채운다 (커밋 금지)
uvicorn app.main:app --reload --port 8002
```

`bootRun` 한 BE 를 여기에 붙이려면 `backend-java/.env` 에 `AI_SERVICE_BASE_URL=http://localhost:8002` 를 넣는다.

### 4. 앱 (Flutter)

```bash
cd frontend
flutter pub get

# 서버 없이 화면만 — mock 서버(고정 응답)에 붙는다
(cd mock && npm start)                     # 별도 터미널, :4010
flutter run                                # APP_PHASE=local (기본)

# 로컬 BE 에 붙기 (위 1 또는 2 를 띄운 상태)
flutter run --dart-define=APP_PHASE=dev
```

| `APP_PHASE` | 붙는 서버 |
|---|---|
| `local` (기본) | `localhost:4010` — mock 서버 |
| `dev` | `127.0.0.1:8000` — 내 PC 의 BE |
| `staging` · `prod` | 지금은 서버가 없다 ([배포](#배포)) |

Android 에뮬레이터에서 로컬 BE 에 붙을 때는 `--dart-define=API_BASE_URL=http://10.0.2.2:8000/api/v1`
을 주거나 `adb reverse tcp:8000 tcp:8000` 을 쓴다.

### 테스트

```bash
cd backend-java && ./gradlew test   # BE (Docker 필요)
cd ai && python -m pytest           # AI (모델 호출은 모킹 — 키 불필요)
cd frontend && flutter test
```

---

## 배포

**지금은 배포 환경이 없다.** 예전 AWS 환경은 더 쓸 수 없고, 새 환경을 구성할 때 배포 구성을 다시 만든다.
옛 구성(EC2 1대 · Docker Compose · Caddy · Blue/Green · SSM · GitHub Actions)은 태그 `python-backend-final` 에 있다.
다시 만들 때 지킬 것은 [infra/README.md](infra/README.md#배포) 를 본다.

### 브랜치 흐름

```
be/… · fe/… · ai/…  ──PR──▶  develop  ──PR(팀 리뷰)──▶  main
```

### 앱 · 평가용 웹

- **Android 앱** — APK 직배포. `flutter build apk --release` 에 붙을 서버의 phase 와 키를 `--dart-define` 으로 준다
  ([frontend/README.md](frontend/README.md#환경변수)).
- **평가용 웹** — BE 이미지(`backend-java/Dockerfile` 의 `release` 단계)가 `flutter build web --base-href /web/` 결과를 품고
  api 가 `/web/` 에서 내려준다.
