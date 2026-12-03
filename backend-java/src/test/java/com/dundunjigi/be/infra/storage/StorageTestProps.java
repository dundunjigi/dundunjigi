package com.dundunjigi.be.infra.storage;

/** 테스트용 local 설정 — 디렉터리는 호출자가 정한다. */
public final class StorageTestProps {
    private StorageTestProps() {}

    public static StorageProperties local(String baseUrl, String dir) {
        return new StorageProperties("local", baseUrl, dir, null, "ap-northeast-2", 3600);
    }
}
