package com.dundunjigi.be.infra.storage;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.dundunjigi.be.support.IntegrationTest;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/** S3 면 서버 디스크를 내주는 길이 없다 — 폴더에 파일이 남아 있어도. */
@TestPropertySource(properties = {"storage.type=s3", "storage.s3-bucket=media-disabled-test",
    "storage.local-dir=build/media-disabled"})
class MediaDisabledTest extends IntegrationTest {

    @Autowired MockMvc mvc;

    @Test
    void mediaIsNotServed() throws Exception {
        Path file = Path.of("build/media-disabled/meals/old.jpg");
        Files.createDirectories(file.getParent());
        Files.writeString(file, "old");

        mvc.perform(get("/media/meals/old.jpg"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error.code").value("NOT_FOUND"));
    }
}
