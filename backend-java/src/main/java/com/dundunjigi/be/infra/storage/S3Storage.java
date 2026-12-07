package com.dundunjigi.be.infra.storage;

import java.time.Duration;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/**
 * 운영 · 스테이징용 — S3 비공개 버킷에 저장하고 presigned URL 로 내준다. Python {@code S3Storage}.
 * URL 은 서명 계산뿐이라 AWS 호출이 없다.
 */
public class S3Storage implements FileStorage {
    private final S3Client client;
    private final S3Presigner presigner;
    private final String bucket;
    private final Duration expires;

    public S3Storage(S3Client client, S3Presigner presigner, String bucket, Duration expires) {
        this.client = client;
        this.presigner = presigner;
        this.bucket = bucket;
        this.expires = expires;
    }

    @Override
    public void save(String key, byte[] data) {
        client.putObject(r -> r.bucket(bucket).key(key).contentType(ContentTypes.of(key)), RequestBody.fromBytes(data));
    }

    @Override
    public String url(String key) {
        return presigner
                .presignGetObject(r -> r.signatureDuration(expires).getObjectRequest(g -> g.bucket(bucket).key(key)))
                .url()
                .toString();
    }

    @Override
    public String clientUrl(String key) {
        // 앱도 워커와 같은 주소로 S3 에서 직접 받는다.
        return url(key);
    }
}
