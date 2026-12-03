package com.dundunjigi.be.support;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.testcontainers.containers.Container.ExecResult;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.images.builder.Transferable;
import org.testcontainers.utility.MountableFile;

/**
 * 테스트 이미지({@link PythonBackendImage})의 Python 3.12 로 스크립트 하나를 돌려 표준출력을 받는다.
 * Python 표준 라이브러리 동작 대조({@code PythonReprParityTest} 등)에 쓴다.
 *
 * <p>입력은 파일로 넣어 표준입력으로 흘린다. 출력은 로그가 아니라 {@code exec} 로 받는다 — docker 로그는 긴 줄을 16KB 에서
 * 쪼갤 수 있어서다. 출력은 스크립트가 ASCII(json ensure_ascii)로 낸다고 가정한다.
 */
public final class PythonScript {

    private PythonScript() {}

    /** 클래스패스 {@code resource} 스크립트를 {@code stdin} 을 표준입력으로 돌리고 표준출력을 돌려준다. 0 이 아닌 종료면 예외. */
    public static String run(String resource, String stdin) {
        try (GenericContainer<?> python = new GenericContainer<>(PythonBackendImage.get())
                .withCopyToContainer(Transferable.of(stdin.getBytes(StandardCharsets.UTF_8)), "/work/in.json")
                .withCopyToContainer(MountableFile.forClasspathResource(resource), "/work/script.py")
                .withCommand("sleep", "600")) {
            python.start();
            ExecResult r = python.execInContainer("sh", "-c", "python /work/script.py < /work/in.json");
            if (r.getExitCode() != 0) {
                throw new IllegalStateException("Python 스크립트 실패 (" + r.getExitCode() + ")\n" + r.getStderr());
            }
            return r.getStdout();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
