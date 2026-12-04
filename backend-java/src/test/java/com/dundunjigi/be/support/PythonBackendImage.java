package com.dundunjigi.be.support;

import java.nio.file.Path;
import org.testcontainers.images.builder.ImageFromDockerfile;

/**
 * Python backend 코드(app/ · alembic/)와 requirements 를 담은 테스트용 이미지. {@link SchemaParityTest} 가 Alembic 스키마를
 * 만들 때만 쓴다 ({@link TestPostgres#runAlembic}). {@code backend/} 를 지울 때(M6b-3) 함께 지운다.
 * JVM 안에서는 한 번만 빌드한다 (같은 인스턴스를 공유하면 Testcontainers 가 빌드 결과를 재사용한다).
 *
 * <p>{@code backend/Dockerfile} 의 {@code app} 단계와 같은 베이스 · requirements 로 인라인 빌드한다.
 * Testcontainers 의 classic builder 는 대상 단계 앞의 모든 단계를 실행해서 {@code web} 단계의
 * {@code COPY --from=frontend} 를 건너뛸 수 없기 때문이다.
 *
 * <p>작업 디렉터리가 {@code backend-java/} 라고 가정한다 ({@code ../backend}).
 */
public final class PythonBackendImage {

    private static ImageFromDockerfile image;

    private PythonBackendImage() {}

    public static synchronized ImageFromDockerfile get() {
        if (image == null) {
            Path backend = Path.of("..", "backend").toAbsolutePath().normalize();
            image = new ImageFromDockerfile("glp1-be-alembic", false)
                    .withFileFromPath("requirements.txt", backend.resolve("requirements.txt"))
                    .withFileFromPath("alembic.ini", backend.resolve("alembic.ini"))
                    .withFileFromPath("alembic", backend.resolve("alembic"))
                    .withFileFromPath("app", backend.resolve("app"))
                    .withDockerfileFromBuilder(b -> b.from("python:3.12-slim")
                            .workDir("/srv")
                            .copy("requirements.txt", "./")
                            .run("pip install --no-cache-dir -r requirements.txt")
                            .copy("alembic.ini", "./")
                            .copy("alembic", "./alembic")
                            .copy("app", "./app")
                            .build());
        }
        return image;
    }
}
