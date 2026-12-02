package com.dundunjigi.be.infra.queue;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class FailureMessageTest {

    @Test
    void prefixesClassNameAndKeepsMessage() {
        assertThat(FailureMessage.of(new IllegalStateException("boom"))).isEqualTo("IllegalStateException: boom");
    }

    @Test
    void dropsSqlDumpAfterTheMarker() {
        assertThat(FailureMessage.of(new RuntimeException("bad\n[SQL: INSERT INTO x VALUES ('비밀')]")))
                .isEqualTo("RuntimeException: bad");
    }

    @Test
    void truncatesTo500Chars() {
        assertThat(FailureMessage.of(new RuntimeException("a".repeat(1000)))).hasSize(500);
    }

    @Test
    void truncatesByCodePoint() {
        String out = FailureMessage.of(new RuntimeException("😀".repeat(600)));
        assertThat(out.codePointCount(0, out.length())).isEqualTo(500);
    }

    @Test
    void sqlExceptionsKeepOnlyTheClassName() {
        // JDBC/Spring 예외 메시지에는 바인딩 값 · 키 값이 실린다
        assertThat(FailureMessage.of(new org.springframework.dao.DataIntegrityViolationException("Key (name)=(비밀)")))
                .isEqualTo("DataIntegrityViolationException");
        assertThat(FailureMessage.of(new java.sql.SQLException("value 비밀"))).isEqualTo("SQLException");
    }

    @Test
    void nullMessageIsPythonEmptyString() {
        assertThat(FailureMessage.of(new IllegalStateException())).isEqualTo("IllegalStateException: ");
    }
}
