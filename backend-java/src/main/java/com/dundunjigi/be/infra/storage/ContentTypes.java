package com.dundunjigi.be.infra.storage;

import java.util.Locale;
import java.util.Map;

/** 업로드 키의 확장자 → ContentType — Python {@code _content_type}. 표준 mimetypes 는 HEIC 를 모른다. */
final class ContentTypes {
    private static final Map<String, String> TABLE = Map.of(
            ".jpg", "image/jpeg",
            ".jpeg", "image/jpeg",
            ".png", "image/png",
            ".webp", "image/webp",
            ".heic", "image/heic",
            ".heif", "image/heif",
            ".gif", "image/gif");

    private ContentTypes() {}

    static String of(String key) {
        return TABLE.getOrDefault(suffix(key).toLowerCase(Locale.ROOT), "application/octet-stream");
    }

    /** Python {@code Path(key).suffix}: 마지막 경로 요소에서 마지막 점부터. 점으로 시작하거나 끝나는 이름은 확장자가 없다. */
    private static String suffix(String key) {
        String name = key.substring(key.lastIndexOf('/') + 1);
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot);
    }
}
