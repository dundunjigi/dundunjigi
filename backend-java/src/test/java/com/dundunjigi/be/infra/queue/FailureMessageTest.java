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
    void wrappedSqlExceptionKeepsOnlyTheTopLevelClassName() {
        // 감싼 쪽 메시지가 원인 메시지(바인딩 값)를 옮겨 싣는 흔한 모양
        java.sql.SQLException cause = new java.sql.SQLException("value 비밀");
        assertThat(FailureMessage.of(new IllegalStateException("wrapped: " + cause.getMessage(), cause)))
                .isEqualTo("IllegalStateException");
    }

    @Test
    void wrappedDataAccessExceptionDeepInTheChainKeepsOnlyTheTopLevelClassName() {
        Exception cause = new org.springframework.dao.DataIntegrityViolationException("Key (name)=(비밀)");
        RuntimeException top = new RuntimeException("outer 비밀", new IllegalArgumentException("mid 비밀", cause));
        assertThat(FailureMessage.of(top)).isEqualTo("RuntimeException");
    }

    @Test
    void wrappedHibernateJdbcExceptionKeepsOnlyTheTopLevelClassName() {
        Exception cause = new org.hibernate.JDBCException("비밀", new java.sql.SQLException("비밀"));
        assertThat(FailureMessage.of(new IllegalStateException("비밀", cause))).isEqualTo("IllegalStateException");
    }

    @Test
    void causeCycleDoesNotLoop() {
        IllegalStateException a = new IllegalStateException("a");
        IllegalArgumentException b = new IllegalArgumentException("b", a);
        a.initCause(b);
        assertThat(FailureMessage.of(a)).isEqualTo("IllegalStateException: a");
    }

    @Test
    void anonymousClassUsesTheFullName() {
        RuntimeException anon = new RuntimeException("boom") {};
        assertThat(FailureMessage.of(anon)).isEqualTo(anon.getClass().getName() + ": boom");
        assertThat(anon.getClass().getName()).isNotEmpty();
    }

    @Test
    void nullMessageIsPythonEmptyString() {
        assertThat(FailureMessage.of(new IllegalStateException())).isEqualTo("IllegalStateException: ");
    }
}
