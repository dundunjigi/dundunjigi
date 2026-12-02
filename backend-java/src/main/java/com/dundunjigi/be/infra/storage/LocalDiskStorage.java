package com.dundunjigi.be.infra.storage;

import org.springframework.stereotype.Component;

/**
 * 로컬 개발용 저장소 주소 — Python {@code LocalDiskStorage.url}. 쓰기({@code save})와 S3 는 M3b.
 * <p>base 끝의 슬래시는 모두 걷고 {@code "/" + key} 를 그대로 붙인다. 인코딩하지 않는다 (Python 과 같다).
 */
@Component
public class LocalDiskStorage implements FileStorage {
    private final String baseUrl;

    public LocalDiskStorage(StorageProperties props) {
        this.baseUrl = props.localBaseUrl().replaceAll("/+$", "");
    }

    @Override
    public String url(String key) {
        return baseUrl + "/" + key;
    }
}
