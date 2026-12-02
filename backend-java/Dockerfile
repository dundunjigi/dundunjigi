# BE (Java) — api 와 worker 가 같은 이미지다. worker 는 SPRING_PROFILES_ACTIVE=worker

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
