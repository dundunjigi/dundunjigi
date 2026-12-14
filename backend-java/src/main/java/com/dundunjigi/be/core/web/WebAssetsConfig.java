package com.dundunjigi.be.core.web;

import java.nio.file.Files;
import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/**
 * 평가용 웹(Flutter web 빌드)을 {@code /web} 으로 내려준다 — Python {@code main.mount_web}. 빌드가 있는 이미지({@code release}
 * 단계)에서만 등록한다. {@code main.dart.js} 파일명에 해시가 없어 매번 재검증하게 한다({@code no-cache}).
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnWebApplication
class WebAssetsConfig implements WebMvcConfigurer {

    private final Path root;

    WebAssetsConfig(@Value("${app.web-dir:web}") String directory) {
        this.root = Path.of(directory).toAbsolutePath().normalize();
    }

    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        if (!Files.isDirectory(root)) {
            return;
        }
        registry.addResourceHandler("/web/**")
                .addResourceLocations(root.toUri().toString())
                .setCacheControl(CacheControl.noCache())
                .setEtagGenerator(FileEtag::of)
                .resourceChain(false)
                .addResolver(new ContainedResourceResolver(root));
    }

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        if (!Files.isDirectory(root)) {
            return;
        }
        registry.addViewController("/web/").setViewName("forward:/web/index.html");
        // Starlette 처럼 쿼리(평가 링크의 ?k=)를 지킨다
        registry.addRedirectViewController("/web", "/web/")
                .setStatusCode(HttpStatus.TEMPORARY_REDIRECT)
                .setKeepQueryParams(true);
    }
}
