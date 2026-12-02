package com.dundunjigi.be.infra.queue;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.hibernate.JDBCException;
import org.springframework.dao.DataAccessException;

/** Python {@code DbTaskQueue.fail} 의 last_error 규칙. 사용자 입력 · SQL 파라미터를 남기지 않는다. */
public final class FailureMessage {

    /** Python {@code _ERROR_MAX_CHARS}. */
    static final int MAX_CHARS = 500;

    private FailureMessage() {}

    public static String of(Throwable exc) {
        String name = exc.getClass().getSimpleName();
        if (name.isEmpty()) { // 익명 클래스
            name = exc.getClass().getName();
        }
        // JDBC · Spring 예외 메시지에는 바인딩 값 · 키 값이 실린다. Python 은 "[SQL:" 로 자르지만 Java 는 형식이 달라 클래스 이름만 남긴다.
        // 감싼 예외도 바깥 메시지에 원인 메시지를 옮겨 싣곤 해서 원인 사슬 어디든 DB 예외가 있으면 그렇다.
        if (involvesDatabase(exc)) {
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

    private static boolean involvesDatabase(Throwable exc) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable t = exc; t != null && seen.add(t); t = t.getCause()) {
            if (t instanceof DataAccessException || t instanceof SQLException || t instanceof JDBCException) {
                return true;
            }
        }
        return false;
    }
}
