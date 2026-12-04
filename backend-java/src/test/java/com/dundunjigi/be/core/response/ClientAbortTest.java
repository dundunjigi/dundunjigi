package com.dundunjigi.be.core.response;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.io.IOException;
import org.apache.catalina.connector.ClientAbortException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** 받는 쪽이 전송 도중에 끊는 일(화면 이탈 · 새로고침)은 서버 오류가 아니다 — Python 처럼 조용히 넘긴다. */
@ExtendWith(OutputCaptureExtension.class)
class ClientAbortTest {

    @RestController
    static class Aborting {
        @GetMapping("/download")
        void download() throws IOException {
            throw new ClientAbortException(new IOException("Broken pipe"));
        }
    }

    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(new Aborting())
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    @Test
    void anAbortedDownloadIsNotAnErrorAndGetsNoBody(CapturedOutput output) throws Exception {
        var response = mvc.perform(get("/download")).andReturn().getResponse();

        assertThat(response.getContentAsString()).isEmpty();
        assertThat(output.getAll()).doesNotContain("처리되지 않은 예외");
    }
}
