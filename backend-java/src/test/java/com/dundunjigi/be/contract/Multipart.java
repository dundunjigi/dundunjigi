package com.dundunjigi.be.contract;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;

/**
 * 계약 비교용 multipart/form-data 본문. 양쪽에 <b>같은 바이트</b>가 나가도록 경계 문자열 · 줄바꿈(CRLF) · 파트 헤더 순서를
 * 고정한다 (JDK 클라이언트에는 multipart 빌더가 없고, 있어도 경계가 매번 달라진다).
 *
 * <pre>{@code
 * Multipart m = Multipart.builder().field("mealType", "LUNCH").file("image", "a.jpg", "image/jpeg", JPEG).build();
 * both("POST", "/api/v1/meals", Map.of("Content-Type", m.contentType(), "X-User-Id", "{user}"), m.body(), v, Set.of());
 * }</pre>
 *
 * @param body        본문 바이트
 * @param contentType {@code multipart/form-data; boundary=…}
 */
public record Multipart(byte[] body, String contentType) {

    public static final String BOUNDARY = "contract-boundary-7d1f";

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();

        private Builder() {}

        /** 텍스트 파트 (UTF-8). */
        public Builder field(String name, String value) {
            return field(name, value.getBytes(StandardCharsets.UTF_8));
        }

        /** 텍스트 파트 — 값을 바이트 그대로 (깨진 UTF-8 등). */
        public Builder field(String name, byte[] value) {
            line("--" + BOUNDARY);
            line("Content-Disposition: form-data; name=\"" + name + "\"");
            line("");
            out.writeBytes(value);
            line("");
            return this;
        }

        /** 파일 파트. {@code contentType} 이 null 이면 파트에 Content-Type 줄을 넣지 않는다. */
        public Builder file(String name, String filename, String contentType, byte[] data) {
            line("--" + BOUNDARY);
            line("Content-Disposition: form-data; name=\"" + name + "\"; filename=\"" + filename + "\"");
            if (contentType != null) {
                line("Content-Type: " + contentType);
            }
            line("");
            out.writeBytes(data);
            line("");
            return this;
        }

        public Multipart build() {
            line("--" + BOUNDARY + "--");
            return new Multipart(out.toByteArray(), "multipart/form-data; boundary=" + BOUNDARY);
        }

        private void line(String s) {
            out.writeBytes(s.getBytes(StandardCharsets.UTF_8));
            out.writeBytes(new byte[] {'\r', '\n'});
        }
    }
}
