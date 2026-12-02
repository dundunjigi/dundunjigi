package com.dundunjigi.be.infra.queue;

import java.sql.SQLException;
import org.springframework.dao.DataAccessException;

/** Python {@code DbTaskQueue.fail} 의 last_error 규칙. 사용자 입력 · SQL 파라미터를 남기지 않는다. */
public final class FailureMessage {

    /** Python {@code _ERROR_MAX_CHARS}. */
    static final int MAX_CHARS = 500;

    private FailureMessage() {}

    public static String of(Throwable exc) {
        String name = exc.getClass().getSimpleName();
        // JDBC · Spring 예외 메시지에는 바인딩 값 · 키 값이 실린다. Python 은 "[SQL:" 로 자르지만 Java 는 형식이 달라 클래스 이름만 남긴다.
        if (exc instanceof DataAccessException || exc instanceof SQLException) {
            return name;
        }
        String message = name + ": " + (exc.getMessage() == null ? "" : exc.getMessage());
        int sql = message.indexOf("\n[SQL:");
        if (sql >= 0) {
            message = message.substring(0, sql);
        }
        // Python 슬라이스는 코드포인트 단위다
        return message.codePointCount(0, message.length()) <= MAX_CHARS
                ? message
                : message.substring(0, message.offsetByCodePoints(0, MAX_CHARS));
    }
}
