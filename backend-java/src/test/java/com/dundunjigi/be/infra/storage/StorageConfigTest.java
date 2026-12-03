package com.dundunjigi.be.infra.storage;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigurations;

class StorageConfigTest {
    private static final String[] BASE = {
        "storage.local-base-url=http://x/media",
        "storage.local-dir=build/tmp/storage-config-test",
        "storage.s3-region=ap-northeast-2",
        "storage.s3-presign-expires-sec=3600",
    };

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(StorageConfig.class)
            .withBean(org.springframework.boot.context.properties.ConfigurationPropertiesBindingPostProcessor.class)
            .withUserConfiguration(Props.class)
            .withPropertyValues(BASE);

    @EnableConfigurationProperties(StorageProperties.class)
    static class Props {}

    private String oldKey;
    private String oldSecret;

    @BeforeEach
    void fakeCreds() {
        oldKey = System.getProperty("aws.accessKeyId");
        oldSecret = System.getProperty("aws.secretAccessKey");
        System.setProperty("aws.accessKeyId", "AKIAFAKEFAKEFAKEFAKE");
        System.setProperty("aws.secretAccessKey", "fakefakefakefakefakefakefakefakefakefake");
    }

    @AfterEach
    void restore() {
        restore("aws.accessKeyId", oldKey);
        restore("aws.secretAccessKey", oldSecret);
    }

    private static void restore(String k, String v) {
        if (v == null) System.clearProperty(k);
        else System.setProperty(k, v);
    }

    @Test
    void local_builds_local_disk_storage() {
        runner.withPropertyValues("storage.type=local").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            assertThat(ctx.getBean(FileStorage.class)).isInstanceOf(LocalDiskStorage.class);
        });
    }

    @Test
    void s3_without_bucket_fails() {
        runner.withPropertyValues("storage.type=s3", "storage.s3-bucket=").run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).hasStackTraceContaining("STORAGE_TYPE=s3 이면 S3_BUCKET 이 필요하다");
        });
    }

    @Test
    void s3_with_bucket_builds_presigned_virtual_host_urls() {
        runner.withPropertyValues("storage.type=s3", "storage.s3-bucket=my-bucket").run(ctx -> {
            assertThat(ctx).hasNotFailed();
            FileStorage fs = ctx.getBean(FileStorage.class);
            assertThat(fs).isInstanceOf(S3Storage.class);
            assertThat(fs.url("meals/a.jpg"))
                    .startsWith("https://my-bucket.s3.ap-northeast-2.amazonaws.com/meals/a.jpg");
        });
    }

    @Test
    void unknown_type_fails() {
        runner.withPropertyValues("storage.type=gcs").run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void presign_expiry_below_60_fails() {
        runner.withPropertyValues("storage.type=local", "storage.s3-presign-expires-sec=59")
                .run(ctx -> assertThat(ctx).hasFailed());
    }
}
