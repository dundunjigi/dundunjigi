package com.dundunjigi.be.infra.storage;

/**
 * 도메인은 이 모양만 안다 — 로컬 디스크인지 S3 인지 모른다.
 * <p>주소가 둘인 이유: 로컬 디스크에서는 누가 받아 가느냐에 따라 주소가 다르다. 워커는 서버 안 주소로, 앱은 자기 서버 주소에
 * 붙일 경로로 받는다. S3 에서는 둘 다 같은 presigned URL 이다.
 */
public interface FileStorage {
    void save(String key, byte[] data);

    /** 서버 안(AI 워커)에서 사진을 받아 갈 주소. */
    String url(String key);

    /** 앱(FE)에 내려줄 주소. */
    String clientUrl(String key);
}
