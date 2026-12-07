package com.dundunjigi.be.core.validation;

import com.dundunjigi.be.core.error.RequestValidationError;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/**
 * JSON 노드를 pydantic v2 lax {@code date} 처럼 읽는다 (speedate 규칙 — MedicationsContractTest 로 Python 과 맞췄다).
 *
 * <ul>
 *   <li>{@code "YYYY-MM-DD"} → 그 날짜 (연도 1 이상, 없는 날짜는 거부)
 *   <li>날짜 + {@code T} · {@code t} · 공백 · {@code _} + {@code hh:mm[:ss[(.|,)소수]]} + 선택 시간대
 *       ({@code Z} · {@code ±hh:mm} · {@code ±hhmm}, ±23:59 까지) → 시각이 <b>정확히 0시</b>면 쓴 날짜 (시간대는 보지 않는다).
 *       소수는 마이크로초(6자리)까지 남기고 버린다
 *   <li>숫자 · 숫자 문자열 → Unix 시각(UTC). 절댓값이 2×10¹⁰ 을 넘으면 밀리초. <b>하루의 시작과 정확히 같아야</b> 한다.
 *       숫자 문자열은 {@code [+-]정수[.소수[e지수]]} 꼴 — 지수는 소수점이 있을 때만, 앞뒤 공백은 거부
 *   <li>불리언 · 배열 · 객체 → 거부. null 은 부르는 쪽이 먼저 본다
 * </ul>
 */
public final class PydanticDate {

    private static final Pattern DATE = Pattern.compile("(\\d{4})-(\\d{2})-(\\d{2})");
    private static final Pattern DATETIME = Pattern.compile(
            "(\\d{4})-(\\d{2})-(\\d{2})[Tt _](\\d{2}):(\\d{2})(?::(\\d{2})(?:[.,](\\d+))?)?([Zz]|[+-]\\d{2}:?\\d{2})?");
    private static final Pattern EPOCH = Pattern.compile("[+-]?(\\d+(\\.\\d*([eE][+-]?\\d+)?)?|\\.\\d+([eE][+-]?\\d+)?)");
    /** speedate: 이보다 크면 초가 아니라 밀리초로 본다. */
    private static final BigDecimal MS_THRESHOLD = new BigDecimal("2e10");
    private static final BigDecimal MICROS_PER_DAY = BigDecimal.valueOf(86_400_000_000L);

    private PydanticDate() {}

    public static LocalDate parse(JsonNode node, String field) {
        if (node.isIntegralNumber()) {
            return fromEpoch(new BigDecimal(node.bigIntegerValue()), field);
        }
        if (node.isNumber()) {
            double d = node.doubleValue();
            if (!Double.isFinite(d)) {
                throw new RequestValidationError(field, "date");
            }
            return fromEpoch(BigDecimal.valueOf(d), field);
        }
        if (node.isString()) {
            return fromString(node.asString(), field);
        }
        throw new RequestValidationError(field, "date_type");
    }

    private static LocalDate fromString(String s, String field) {
        Matcher m = DATE.matcher(s);
        if (m.matches()) {
            return date(m, field);
        }
        if (EPOCH.matcher(s).matches()) {
            return fromEpoch(new BigDecimal(s), field);
        }
        m = DATETIME.matcher(s);
        if (!m.matches()) {
            throw new RequestValidationError(field, "date");
        }
        LocalDate date = date(m, field);
        int hour = num(m, 4);
        int minute = num(m, 5);
        int second = m.group(6) == null ? 0 : num(m, 6);
        if (hour > 23 || minute > 59 || second > 59 || !validOffset(m.group(8))) {
            throw new RequestValidationError(field, "date");
        }
        String fraction = m.group(7) == null ? "" : m.group(7);
        String micros = (fraction + "000000").substring(0, 6); // 마이크로초 아래는 버린다
        if (hour != 0 || minute != 0 || second != 0 || !micros.equals("000000")) {
            throw new RequestValidationError(field, "date_inexact");
        }
        return date;
    }

    private static LocalDate date(Matcher m, String field) {
        try {
            if (num(m, 1) < 1) {
                throw new RequestValidationError(field, "date");
            }
            return LocalDate.of(num(m, 1), num(m, 2), num(m, 3));
        } catch (DateTimeException e) {
            throw new RequestValidationError(field, "date");
        }
    }

    private static boolean validOffset(String o) {
        if (o == null || o.equalsIgnoreCase("Z")) {
            return true;
        }
        String digits = o.replace(":", "");
        return digits.length() == 5
                && Integer.parseInt(digits.substring(1, 3)) <= 23
                && Integer.parseInt(digits.substring(3, 5)) <= 59;
    }

    private static LocalDate fromEpoch(BigDecimal value, String field) {
        BigDecimal seconds = value.abs().compareTo(MS_THRESHOLD) > 0 ? value.movePointLeft(3) : value;
        BigDecimal micros = seconds.movePointRight(6).setScale(0, RoundingMode.HALF_EVEN);
        BigDecimal[] dayAndRest = micros.divideAndRemainder(MICROS_PER_DAY);
        if (dayAndRest[1].signum() != 0) {
            throw new RequestValidationError(field, "date_inexact");
        }
        try {
            LocalDate d = LocalDate.ofEpochDay(dayAndRest[0].longValueExact());
            if (d.getYear() < 1 || d.getYear() > 9999) {
                throw new RequestValidationError(field, "date");
            }
            return d;
        } catch (ArithmeticException | DateTimeException e) {
            throw new RequestValidationError(field, "date");
        }
    }

    private static int num(Matcher m, int group) {
        return Integer.parseInt(m.group(group));
    }
}
