package com.dundunjigi.be.infra.storage;

import java.time.Duration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

/** 저장소 선택. api · worker 프로파일 모두에서 뜬다 (프로파일 조건 없음). */
@Configuration(proxyBeanMethods = false)
public class StorageConfig {

    @Bean
    FileStorage fileStorage(StorageProperties p) {
        if (!"s3".equals(p.type())) {
            return new LocalDiskStorage(p);
        }
        Region region = Region.of(p.s3Region());
        // 자격 증명은 기본 체인(EC2 인스턴스 역할)에서 받는다. virtual-host 주소 → <버킷>.s3.<리전>.amazonaws.com
        S3Configuration cfg = S3Configuration.builder().pathStyleAccessEnabled(false).build();
        S3Client client = S3Client.builder()
                .region(region)
                .serviceConfiguration(cfg)
                .httpClient(UrlConnectionHttpClient.create())
                .build();
        S3Presigner presigner =
                S3Presigner.builder().region(region).serviceConfiguration(cfg).build();
        return new S3Storage(client, presigner, p.s3Bucket(), Duration.ofSeconds(p.s3PresignExpiresSec()));
    }
}
