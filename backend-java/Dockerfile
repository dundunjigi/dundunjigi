# BE (Java) — api 와 worker 가 같은 이미지다. worker 는 SPRING_PROFILES_ACTIVE=worker
#
# 끝 단계가 둘이다.
#   app     : BE 만. 지금의 compose 가 쓴다 (target: app 을 꼭 준다 — 마지막 단계는 release 다)
#   release : app + 평가용 웹(/srv/web). frontend 폴더를 추가 빌드 컨텍스트(이름: frontend)로 받는다.
#             이 단계를 쓰는 compose 가 additional_contexts 로 줘야 한다(지금은 쓰는 compose 가 없다)

# 이 단계는 backend/Dockerfile 과 같아야 한다(Flutter 버전 포함). Python 삭제(M6b) 전까지 둘 다 둔다.
# ── 평가용 웹 ─────────────────────────────────────────────────
FROM debian:bookworm-slim AS web

RUN apt-get update \
    && apt-get install -y --no-install-recommends ca-certificates curl git unzip xz-utils \
    && rm -rf /var/lib/apt/lists/*

# FE 와 같은 Flutter 버전이어야 한다 — pubspec.lock 의 SDK 고정 패키지가 버전마다 달라
# 다르면 --enforce-lockfile 에서 빌드가 멈춘다. 공식 저장소의 릴리스 태그를 그대로 받는다
# (Flutter 이미지는 새 patch 버전이 늦게 올라와 버전을 맞출 수 없을 때가 있다).
ARG FLUTTER_VERSION=3.44.8
RUN git clone --depth 1 --branch ${FLUTTER_VERSION} https://github.com/flutter/flutter.git /opt/flutter
ENV PATH=/opt/flutter/bin:$PATH
RUN flutter config --no-analytics --no-cli-animations \
    && flutter precache --web

WORKDIR /src

# 의존성 먼저 — FE 코드만 바뀐 배포는 pub get 레이어를 캐시에서 쓴다
COPY --from=frontend pubspec.yaml pubspec.lock ./
RUN flutter pub get --enforce-lockfile

COPY --from=frontend . .
# 데모 키는 넣지 않는다. 웹 파일은 키 없이 내려가므로 넣으면 누구나 꺼낸다 —
# 키는 평가자에게 주는 링크(?k=)에 담긴다 (frontend/README.md "웹").
RUN flutter build web --release --base-href /web/

# ── BE ────────────────────────────────────────────────────────
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
# 4GiB 서버에서 운영 컨테이너 옆에서 빌드한다. 빌드 컨테이너는 mem_limit · oom_score_adj 가 없어 커지면
# 운영이 OOM 으로 죽을 수 있다 — Gradle 메모리를 묶는다. --no-daemon 이어도 Gradle 은 빌드용 JVM 을 하나 더
# 띄운다(single-use daemon): 런처(GRADLE_OPTS)는 작게, 빌드 JVM(org.gradle.jvmargs)은 힙 · 메타스페이스를 묶는다.
# jvmargs 를 주면 Gradle 기본 메타스페이스 상한이 사라지므로 같이 적는다. Java 컴파일은 툴체인(21)이 이 JDK 라
# 빌드 JVM 안에서 돈다. 사용자 홈 gradle.properties 라 저장소에 gradle.properties 가 생겨도 이 값이 이긴다.
ENV GRADLE_OPTS="-Xmx64m"
RUN mkdir -p /root/.gradle \
    && printf 'org.gradle.jvmargs=-Xmx384m -XX:MaxMetaspaceSize=256m\norg.gradle.workers.max=1\n' > /root/.gradle/gradle.properties
# 의존성 먼저 — 코드만 바뀐 빌드는 이 레이어를 캐시에서 쓴다
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle/ gradle/
RUN chmod +x gradlew && ./gradlew --no-daemon dependencies > /dev/null
COPY src/ src/
RUN ./gradlew --no-daemon bootJar -x test

FROM eclipse-temurin:21-jre AS app
# healthcheck 용. 검사마다 JVM 을 띄우지 않는다(t3 는 CPU 크레딧제).
RUN apt-get update \
    && apt-get install -y --no-install-recommends curl \
    && rm -rf /var/lib/apt/lists/*
WORKDIR /srv
COPY --from=build /src/build/libs/*.jar app.jar
# 컨테이너 메모리 한도(compose mem_limit) 안에서 힙을 잡는다
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75"

# 배포마다 바뀌므로 맨 끝에 둔다. deploy.sh 가 git 에서 읽어 넘기고 /health 가 그대로 낸다.
ARG GIT_SHA=""
ARG APP_VERSION=""
ENV GIT_SHA=$GIT_SHA \
    APP_VERSION=$APP_VERSION
LABEL org.opencontainers.image.revision=$GIT_SHA \
      org.opencontainers.image.version=$APP_VERSION

EXPOSE 8000
CMD ["java", "-jar", "app.jar"]

# ── 웹 포함 ───────────────────────────────────────────────────
# app 을 그대로 잇고 웹만 더한다. GIT_SHA · APP_VERSION · CMD 는 app 에서 물려받는다.
FROM app AS release

COPY --from=web /src/build/web ./web/
