package com.dundunjigi.be.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodyHandlers;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.containers.MinIOContainer;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3Configuration;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Testcontainers
class S3StorageTest {
    @Container
    static MinIOContainer minio = new MinIOContainer(
            // minio/minio 는 Docker Hub 에서 내려갔다. bitnamilegacy 는 같은 MinIO 바이너리의 미러다.
            DockerImageName.parse("bitnamilegacy/minio:2025.7.23").asCompatibleSubstituteFor("minio/minio"))
            // bitnami 이미지는 자기 entrypoint 가 command 를 무시한다 — minio 를 직접 띄운다
            .withCreateContainerCmdModifier(c -> c.withEntrypoint("/opt/bitnami/minio/bin/minio").withCmd("server", "/tmp/data"));

    S3Storage storage() {
        AwsBasicCredentials creds = AwsBasicCredentials.create(minio.getUserName(), minio.getPassword());
        // MinIO 는 가상 호스트 주소를 못 받는다 (테스트만)
        S3Configuration pathStyle = S3Configuration.builder().pathStyleAccessEnabled(true).build();
        URI endpoint = URI.create(minio.getS3URL());
        S3Client client = S3Client.builder()
                .region(Region.AP_NORTHEAST_2)
                .endpointOverride(endpoint)
                .credentialsProvider(StaticCredentialsProvider.create(creds))
                .serviceConfiguration(pathStyle)
                .httpClient(UrlConnectionHttpClient.create())
                .build();
        try {
            client.createBucket(b -> b.bucket("meals-test"));
        } catch (software.amazon.awssdk.services.s3.model.BucketAlreadyOwnedByYouException ignored) {
            // 테스트 간 공유 컨테이너
        }
        S3Presigner presigner = S3Presigner.builder()
                .region(Region.AP_NORTHEAST_2)
                .endpointOverride(endpoint)
                .credentialsProvider(StaticCredentialsProvider.create(creds))
                .serviceConfiguration(pathStyle)
                .build();
        return new S3Storage(client, presigner, "meals-test", Duration.ofSeconds(3600));
    }

    private static HttpResponse<byte[]> get(String url) throws Exception {
        return HttpClient.newHttpClient()
                .send(HttpRequest.newBuilder(URI.create(url)).build(), BodyHandlers.ofByteArray());
    }

    @Test
    void saved_object_downloads_through_presigned_url_with_content_type() throws Exception {
        S3Storage s = storage();
        byte[] jpeg = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 1, 2, 3};
        s.save("meals/a.JPG", jpeg);
        HttpResponse<byte[]> r = get(s.url("meals/a.JPG"));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.body()).isEqualTo(jpeg);
        assertThat(r.headers().firstValue("Content-Type")).hasValue("image/jpeg");
        assertThat(s.clientUrl("meals/a.JPG")).contains("X-Amz-Expires=3600");
    }

    @Test
    void unknown_extension_is_octet_stream() throws Exception {
        S3Storage s = storage();
        s.save("meals/a.bin", new byte[] {1});
        HttpResponse<byte[]> r = get(s.url("meals/a.bin"));
        assertThat(r.statusCode()).isEqualTo(200);
        assertThat(r.headers().firstValue("Content-Type")).hasValue("application/octet-stream");
    }
}
