# BE (Java) — M0 에는 api 만. worker 는 M3 에서 같은 이미지에 프로파일로 더한다.

FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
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
