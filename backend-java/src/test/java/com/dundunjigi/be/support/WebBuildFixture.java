package com.dundunjigi.be.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** Flutter web 빌드를 흉내 낸 파일. 녹화한 Python 의 {@code /web} 응답이 이 이름 · 내용이라 바꾸면 계약 비교가 어긋난다. */
public final class WebBuildFixture {

    public static final Map<String, byte[]> FILES = files(
            "index.html", "main.dart.js", "flutter_bootstrap.js", "manifest.json", "version.json", "favicon.png",
            "style.css", "worker.mjs", "icons/Icon.svg", "canvaskit/canvaskit.wasm", "canvaskit/canvaskit.js.symbols",
            "assets/AssetManifest.bin", "assets/fonts/MaterialIcons.otf", "assets/fonts/Pretendard.ttf",
            "assets/shaders/ink_sparkle.frag", "assets/NOTICES");

    private WebBuildFixture() {}

    public static void writeTo(Path directory) {
        FILES.forEach((name, data) -> {
            try {
                Path file = directory.resolve(name);
                Files.createDirectories(file.getParent());
                Files.write(file, data);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        });
    }

    private static Map<String, byte[]> files(String... names) {
        Map<String, byte[]> files = new LinkedHashMap<>();
        for (String name : names) {
            files.put(name, ("web-build:" + name).getBytes(StandardCharsets.UTF_8));
        }
        return Collections.unmodifiableMap(files);
    }
}
