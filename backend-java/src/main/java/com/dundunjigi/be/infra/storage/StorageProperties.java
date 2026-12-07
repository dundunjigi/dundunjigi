package com.dundunjigi.be.infra.storage;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * 파일 저장소 설정 — Python {@code StorageSettings}.
 *
 * @param type {@code local} | {@code s3}
 * @param localBaseUrl local 구현이 워커에게 주는 URL 의 앞부분
 * @param localDir local 구현이 파일을 쓰는 디렉터리
 * @param s3Bucket {@code type=s3} 일 때 필수
 * @param s3Region 서울 고정 — 팀 계정은 다른 리전 요청을 SCP 로 막는다
 * @param s3PresignExpiresSec presigned URL 유효 시간 (SigV4 상한 7일)
 */
@Validated
@ConfigurationProperties("storage")
public record StorageProperties(
        @NotBlank @Pattern(regexp = "local|s3") String type,
        @NotBlank String localBaseUrl,
        @NotBlank String localDir,
        String s3Bucket,
        @NotBlank String s3Region,
        @Min(60) @Max(604800) int s3PresignExpiresSec) {

    @AssertTrue(message = "STORAGE_TYPE=s3 이면 S3_BUCKET 이 필요하다")
    public boolean isBucketPresentForS3() {
        return !"s3".equals(type) || (s3Bucket != null && !s3Bucket.isBlank());
    }
}
