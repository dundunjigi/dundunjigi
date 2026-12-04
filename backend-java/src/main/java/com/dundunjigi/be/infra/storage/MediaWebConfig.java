package com.dundunjigi.be.infra.storage;

import com.dundunjigi.be.core.web.ContainedResourceResolver;
import com.dundunjigi.be.core.web.FileEtag;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 로컬 저장소의 사진을 {@code /media} 로 내려준다 — Python {@code main.mount_media}. S3 면 등록하지 않는다(서버 디스크의 옛
 * 사진이 계속 나가지 않게). 접근 제어는 Caddy 의 데모 키가 맡는다.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
class MediaWebConfig implements WebMvcConfigurer {

    private final StorageProperties storage;

    MediaWebConfig(StorageProperties storage) {
        this.storage = storage;
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (!"local".equals(storage.type())) {
            return;
        }
        Path root = Path.of(storage.localDir()).toAbsolutePath().normalize();
        try {
            Files.createDirectories(root); // toUri 는 있는 폴더에만 끝 슬래시를 붙인다
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        registry.addResourceHandler("/media/**")
                .addResourceLocations(root.toUri().toString())
                .setEtagGenerator(FileEtag::of)
                .resourceChain(false)
                .addResolver(new ContainedResourceResolver(root));
    }
}
