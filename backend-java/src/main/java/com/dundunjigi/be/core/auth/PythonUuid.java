package com.dundunjigi.be.core.auth;

import java.util.UUID;
import java.util.regex.Pattern;

/** Python {@code uuid.UUID(str)} 와 같은 규칙으로 UUID 문자열을 읽는다. */
public final class PythonUuid {

    private static final Pattern HEX32 = Pattern.compile("[0-9a-fA-F]{32}");

    private PythonUuid() {}

    public static UUID parse(String raw) {
        String hex = raw.replace("urn:", "").replace("uuid:", "");
        hex = stripBraces(hex).replace("-", "");
        if (!HEX32.matcher(hex).matches()) {
            throw new IllegalArgumentException("badly formed hexadecimal UUID string");
        }
        long most = Long.parseUnsignedLong(hex.substring(0, 16), 16);
        long least = Long.parseUnsignedLong(hex.substring(16), 16);
        return new UUID(most, least);
    }

    /** Python str.strip('{}') — 앞뒤의 { } 를 몇 개든 지운다. */
    private static String stripBraces(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && (s.charAt(start) == '{' || s.charAt(start) == '}')) start++;
        while (end > start && (s.charAt(end - 1) == '{' || s.charAt(end - 1) == '}')) end--;
        return s.substring(start, end);
    }
}
