package com.dundunjigi.be.contract;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * Python 응답과 Java 응답의 JSON 이 계약상 같은지 본다. 차이 목록을 돌려주고, 빈 목록이면 같다.
 *
 * <ul>
 *   <li>객체는 키 집합이 같아야 한다 ({@code null} 값 키가 빠진 것도 차이).
 *   <li>배열은 길이가 같아야 하고 원소를 순서대로 비교한다.
 *   <li>숫자는 값으로 비교한다 ({@code 70.0} == {@code 70}). 숫자와 문자열은 다른 타입이다.
 *   <li>UUID 문자열은 둘 다 UUID 형식이면 같다 — 양쪽 DB 행이 달라 id 가 다르다.
 *   <li>UUID 를 품은 문자열(오류 메시지 · {@code /media/meals/<uuid>.jpg})은 둘 다 UUID 를 품고 있으면 UUID 를 {@code <uuid>} 로
 *       바꾼 뒤 같아야 한다.
 *   <li>ISO 시각 문자열은 <b>형식 서명</b>(소수 자리수 · 오프셋 표기)이 같으면 같다 — 값은 요청 시각마다 다르다.
 *   <li>그 외 문자열 · 불리언 · null 은 정확히 같아야 한다.
 * </ul>
 *
 * <p>차이마다 JSON 경로({@code $.data.weightKg})를 앞에 붙인다.
 */
public final class JsonShape {

    private static final Pattern UUID = Pattern.compile("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$");
    private static final Pattern UUID_INSIDE =
            Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern TIMESTAMP =
            Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})$");

    private JsonShape() {}

    public static List<String> compare(JsonNode python, JsonNode java) {
        List<String> diffs = new ArrayList<>();
        compare("$", python, java, diffs);
        return diffs;
    }

    private static void compare(String path, JsonNode py, JsonNode jv, List<String> diffs) {
        if (py.isNumber() && jv.isNumber()) {
            if (py.decimalValue().compareTo(jv.decimalValue()) != 0) {
                diffs.add(path + ": python=" + py + " java=" + jv);
            }
            return;
        }
        if (py.getNodeType() != jv.getNodeType()) {
            diffs.add(path + ": 타입 python=" + py.getNodeType() + "(" + py + ") java=" + jv.getNodeType() + "(" + jv + ")");
            return;
        }
        if (py.isObject()) {
            compareObjects(path, py, jv, diffs);
        } else if (py.isArray()) {
            if (py.size() != jv.size()) {
                diffs.add(path + ": 배열 길이 python=" + py.size() + " java=" + jv.size());
            }
            for (int i = 0; i < Math.min(py.size(), jv.size()); i++) {
                compare(path + "[" + i + "]", py.get(i), jv.get(i), diffs);
            }
        } else if (py.isString()) {
            compareStrings(path, py.asString(), jv.asString(), diffs);
        } else if (!py.equals(jv)) { // 불리언 · null
            diffs.add(path + ": python=" + py + " java=" + jv);
        }
    }

    private static void compareObjects(String path, JsonNode py, JsonNode jv, List<String> diffs) {
        Set<String> keys = new LinkedHashSet<>(py.propertyNames());
        keys.addAll(jv.propertyNames());
        for (String key : keys) {
            String child = path + "." + key;
            if (!jv.has(key)) {
                diffs.add(child + ": java 에 없음 (python=" + py.get(key) + ")");
            } else if (!py.has(key)) {
                diffs.add(child + ": python 에 없음 (java=" + jv.get(key) + ")");
            } else {
                compare(child, py.get(key), jv.get(key), diffs);
            }
        }
    }

    private static void compareStrings(String path, String py, String jv, List<String> diffs) {
        if (UUID.matcher(py).matches() && UUID.matcher(jv).matches()) {
            return;
        }
        String pySig = timestampSignature(py);
        String jvSig = timestampSignature(jv);
        if (pySig != null && jvSig != null) {
            if (!pySig.equals(jvSig)) {
                diffs.add(path + ": 시각 형식 python=" + pySig + " java=" + jvSig + " (\"" + py + "\" / \"" + jv + "\")");
            }
            return;
        }
        if (py.equals(jv)) {
            return;
        }
        if (UUID_INSIDE.matcher(py).find() && UUID_INSIDE.matcher(jv).find()
                && withoutUuids(py).equals(withoutUuids(jv))) {
            return;
        }
        diffs.add(path + ": python=\"" + py + "\" java=\"" + jv + "\"");
    }

    /** UUID 를 {@code <uuid>} 로 바꾼다. */
    static String withoutUuids(String s) {
        return UUID_INSIDE.matcher(s).replaceAll("<uuid>");
    }

    /** 시각 문자열이면 {@code 소수자리수|오프셋표기} (예 {@code 6|+09:00}, {@code 0|Z}), 아니면 null. */
    static String timestampSignature(String s) {
        Matcher m = TIMESTAMP.matcher(s);
        if (!m.matches()) {
            return null;
        }
        int fraction = m.group(1) == null ? 0 : m.group(1).length() - 1;
        return fraction + "|" + m.group(2);
    }
}
