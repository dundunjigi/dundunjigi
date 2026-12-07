package com.dundunjigi.be.infra.storage;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * 로컬 개발용 저장소 — Python {@code LocalDiskStorage}. 디스크에 쓰고 {@code /media} 정적 파일 주소를 돌려준다.
 * <p>base 끝의 슬래시는 모두 걷고 {@code "/" + key} 를 그대로 붙인다. 인코딩하지 않는다 (Python 과 같다).
 * 진짜 presigned URL 이 아니다.
 */
public class LocalDiskStorage implements FileStorage {
    private final Path directory;
    private final String baseUrl;

    public LocalDiskStorage(StorageProperties props) {
        this.directory = Path.of(props.localDir());
        this.baseUrl = props.localBaseUrl().replaceAll("/+$", "");
        try {
            Files.createDirectories(directory);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public void save(String key, byte[] data) {
        Path path = directory.resolve(key);
        try {
            Files.createDirectories(path.getParent());
            Files.write(path, data);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Override
    public String url(String key) {
        return baseUrl + "/" + key;
    }

    @Override
    public String clientUrl(String key) {
        // 앱은 이 경로에 자기가 붙은 서버 주소를 붙인다 (FE ApiConfig.mediaUrl).
        return "/media/" + key;
    }
}
