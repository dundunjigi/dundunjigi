package com.dundunjigi.be.core.web;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.web.servlet.resource.PathResourceResolver;

/**
 * 실제 경로(심볼릭 링크를 푼 것)가 폴더 안에 있는 일반 파일만 내준다 — Starlette {@code StaticFiles} 의
 * {@code follow_symlink=False} 와 같다. 폴더는 내주지 않는다.
 */
public class ContainedResourceResolver extends PathResourceResolver {

    private final Path root;

    public ContainedResourceResolver(Path root) {
        this.root = root;
    }

    @Override
    protected Resource getResource(String resourcePath, Resource location) throws IOException {
        Resource resource = super.getResource(resourcePath, location);
        if (resource == null) {
            return null;
        }
        Path real = resource.getFile().toPath().toRealPath();
        if (!Files.isRegularFile(real) || !real.startsWith(root.toRealPath())) {
            return null;
        }
        String name = resource.getFilename();
        return name != null && name.toLowerCase(Locale.ROOT).endsWith(".webp")
                ? new OctetStreamResource(resource.getFile().toPath())
                : resource;
    }

    /**
     * Python 이미지(python:3.12-slim)의 {@code mimetypes} 는 webp 를 몰라 {@code application/octet-stream} 으로 낸다. Spring 은
     * 서블릿 · MIME 표에서 파일 이름으로 타입을 고르므로 이름을 감춰 같은 값이 나가게 한다.
     */
    private static final class OctetStreamResource extends FileSystemResource {

        private OctetStreamResource(Path path) {
            super(path);
        }

        @Override
        public String getFilename() {
            return null;
        }
    }
}
