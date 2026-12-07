package com.dundunjigi.be.core.web;

import java.io.IOException;
import java.io.UncheckedIOException;
import org.springframework.core.io.Resource;

/**
 * 수정 시각 · 크기로 만든 ETag. {@code Last-Modified} 만 두면 옛 이미지로 롤백했을 때(파일 시각이 더 이르다) 304 가 나가
 * 새 화면이 남는다. 값은 Python 과 맞추지 않는다.
 */
public final class FileEtag {

    private FileEtag() {}

    public static String of(Resource resource) {
        try {
            return "\"" + Long.toHexString(resource.lastModified()) + "-" + Long.toHexString(resource.contentLength())
                    + "\"";
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
