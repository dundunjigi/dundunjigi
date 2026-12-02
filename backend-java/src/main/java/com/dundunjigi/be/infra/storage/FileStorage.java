package com.dundunjigi.be.infra.storage;

/** 도메인은 이 모양만 안다 — 로컬 디스크인지 S3 인지 모른다. */
public interface FileStorage {
    /** 서버 안(AI 워커)에서 사진을 받아 갈 주소. */
    String url(String key);
}
