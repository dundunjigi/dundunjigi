package com.dundunjigi.be.core.time;

import java.nio.charset.StandardCharsets;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Locale;
import java.util.Optional;

/**
 * Python 3.12 {@code datetime.fromisoformat} · {@code datetime.isoformat()} 을 글자 단위로 맞춘다
 * ({@code PythonIsoFormatParityTest} 가 테스트 이미지의 Python 3.12 와 대조한다).
 *
 * <p><b>옮긴 대상은 C 구현이다.</b> CPython 이 실제로 쓰는 것은 {@code Modules/_datetimemodule.c} 이고
 * {@code Lib/_pydatetime.py} 는 C 모듈이 없을 때의 대체 구현이라 동작이 다르다 — 예: 순수 Python 은 {@code int(" 3")} 를
 * 받지만 C 는 ASCII 숫자만 받고, 시간대 기호를 C 는 앞에서부터 처음 나온 {@code Z/+/-} 로, Python 은 {@code -} → {@code +} →
 * {@code Z} 순으로 찾는다. 그래서 C 3.12.16 의 다음 함수를 UTF-8 바이트 배열(끝에 NUL) 위에서 줄 단위로 옮겼다:
 * {@code datetime_fromisoformat} · {@code _sanitize_isoformat_str} · {@code _find_isoformat_datetime_separator} ·
 * {@code parse_isoformat_date} · {@code iso_to_ymd} · {@code parse_isoformat_time} · {@code parse_hh_mm_ss_ff} ·
 * {@code parse_digits} · {@code tzinfo_from_isoformat_results} 와 생성자 범위 검사({@code check_date_args} ·
 * {@code check_time_args} · {@code new_timezone} 의 ±24시간 미만). NUL 글자가 C 에서 문자열 끝처럼 읽히는 것까지 같다
 * (예: {@code "…Z\0"} 를 받는다).
 *
 * <p><b>알려진 차이</b>: Python 은 ±24시간 미만 오프셋(예: {@code +19:00})을 받지만 {@link ZoneOffset} 은 ±18시간까지라
 * 그 범위를 넘는 오프셋은 empty 를 돌려준다. Python 쪽도 그런 값은 Postgres timestamptz(±15:59 까지)에 넣지 못한다.
 */
public final class PythonIsoFormat {

    private static final int[] CORRECTION = {100000, 10000, 1000, 100, 10};
    private static final long DAY_US = 86_400L * 1_000_000;

    private PythonIsoFormat() {}

    /** {@code datetime.fromisoformat(s)} — 받으면 값, {@code ValueError} 면 empty. */
    public static Optional<PyDateTime> parse(String s) {
        // _sanitize_isoformat_str — 길이는 글자(코드포인트) 수, 7 · 8 · 10 번째 자리의 서로게이트 하나만 T 로 바꾼다
        int[] cps = s.codePoints().toArray();
        if (cps.length < 7) {
            return Optional.empty();
        }
        for (int pos : new int[] {7, 8, 10}) {
            if (pos > cps.length) {
                break;
            }
            if (pos < cps.length && isSurrogate(cps[pos])) {
                cps[pos] = 'T';
                break;
            }
        }
        // PyUnicode_AsUTF8AndSize — 남은 서로게이트는 UnicodeEncodeError → invalid string
        for (int cp : cps) {
            if (isSurrogate(cp)) {
                return Optional.empty();
            }
        }
        byte[] utf8 = new String(cps, 0, cps.length).getBytes(StandardCharsets.UTF_8);
        return new Parser(Arrays.copyOf(utf8, utf8.length + 1), utf8.length).run();
    }

    /** {@code datetime.isoformat()} — 마이크로초 0 이면 생략, 오프셋 {@code +HH:MM[:SS[.ffffff]]}, UTC 도 {@code +00:00}. */
    public static String isoformat(OffsetDateTime t) {
        return isoformat(t.toLocalDateTime(), t.getOffset().getTotalSeconds() * 1_000_000L);
    }

    /** {@code offsetMicros} 가 null 이면 naive. */
    static String isoformat(LocalDateTime local, Long offsetMicros) {
        StringBuilder b = new StringBuilder(32);
        b.append(String.format(Locale.ROOT, "%04d-%02d-%02dT%02d:%02d:%02d", local.getYear(), local.getMonthValue(),
                local.getDayOfMonth(), local.getHour(), local.getMinute(), local.getSecond()));
        int us = local.getNano() / 1_000;
        if (us != 0) {
            b.append(String.format(Locale.ROOT, ".%06d", us));
        }
        if (offsetMicros != null) {
            // format_utcoffset: 음수면 부호를 떼고 hh · mm · ss · us 로 나눈다
            long off = offsetMicros;
            b.append(off < 0 ? '-' : '+');
            off = Math.abs(off);
            long sec = off / 1_000_000;
            long rem = off % 1_000_000;
            b.append(String.format(Locale.ROOT, "%02d:%02d", sec / 3600, sec / 60 % 60));
            if (sec % 60 != 0 || rem != 0) {
                b.append(String.format(Locale.ROOT, ":%02d", sec % 60));
                if (rem != 0) {
                    b.append(String.format(Locale.ROOT, ".%06d", rem));
                }
            }
        }
        return b.toString();
    }

    private static boolean isSurrogate(int cp) {
        return cp >= 0xD800 && cp <= 0xDFFF;
    }

    /** C 포인터 연산을 인덱스로 옮긴 것. {@code b[len]} 은 NUL 종단. */
    private static final class Parser {
        private final byte[] b;
        private final int len;
        private int year;
        private int month;
        private int day;
        private int hour;
        private int minute;
        private int second;
        private int microsecond;
        private int tzoffset;
        private int tzusec;
        /** parse_digits 결과 자리 — C 의 {@code int *var}. */
        private int digitsValue;

        Parser(byte[] b, int len) {
            this.b = b;
            this.len = len;
        }

        /** C 에서는 NUL 종단 밖을 읽는 경로가 없다. 혹시 모를 범위 밖은 NUL 로 본다 (예외 대신 실패로 끝나게). */
        private int at(int i) {
            return i >= 0 && i < b.length ? b[i] & 0xff : 0;
        }

        private static boolean isDigit(int c) {
            return c >= '0' && c <= '9';
        }

        /** {@code parse_digits(ptr, var, n)} — 성공하면 다음 위치, 실패면 -1. 값은 {@link #digitsValue} 에 더한다. */
        private int parseDigits(int p, int n) {
            for (int i = 0; i < n; i++) {
                int c = at(p++);
                if (!isDigit(c)) {
                    return -1;
                }
                digitsValue = digitsValue * 10 + (c - '0');
            }
            return p;
        }

        Optional<PyDateTime> run() {
            long sep = findSeparator();
            int rv = parseDate(sep);
            int timeRv = 0;
            if (rv == 0 && len > sep) {
                // In UTF-8, the length of multi-byte characters is encoded in the MSB
                int p = (int) sep;
                int c = at(p);
                if ((c & 0x80) == 0) {
                    p += 1;
                } else {
                    switch (c & 0xf0) {
                        case 0xe0 -> p += 3;
                        case 0xf0 -> p += 4;
                        default -> p += 2;
                    }
                }
                timeRv = parseTime(p, len - p);
                rv = timeRv;
            }
            if (rv < 0) {
                return Optional.empty();
            }
            // tzinfo_from_isoformat_results + new_timezone: 0 초면 UTC (마이크로초는 버린다), ±24시간 미만이어야
            Long offsetUs = null;
            if (timeRv == 1) {
                offsetUs = tzoffset == 0 ? 0L : tzoffset * 1_000_000L + tzusec;
                if (offsetUs <= -DAY_US || offsetUs >= DAY_US) {
                    return Optional.empty();
                }
            }
            // check_date_args · check_time_args
            if (year < 1 || year > 9999 || month < 1 || month > 12 || hour > 23 || minute > 59 || second > 59) {
                return Optional.empty();
            }
            LocalDateTime local;
            try {
                local = LocalDateTime.of(year, month, day, hour, minute, second, microsecond * 1_000);
            } catch (DateTimeException e) { // 그 달에 없는 날
                return Optional.empty();
            }
            if (offsetUs == null) {
                return Optional.of(new PyDateTime(local, null, 0));
            }
            long offsetSec = offsetUs / 1_000_000; // 0 쪽으로 자름 — 나머지와 부호가 같다
            if (Math.abs(offsetSec) > 18 * 3600) {
                return Optional.empty(); // 알려진 차이 (클래스 Javadoc)
            }
            return Optional.of(new PyDateTime(local, ZoneOffset.ofTotalSeconds((int) offsetSec),
                    (int) (offsetUs % 1_000_000)));
        }

        /** {@code _find_isoformat_datetime_separator} — -1 은 C 와 같이 그대로 돌려준다. */
        private long findSeparator() {
            if (len == 7) {
                return 7;
            }
            if (at(4) == '-') {
                if (at(5) == 'W') {
                    if (len < 8) {
                        return -1;
                    }
                    if (len > 8 && at(8) == '-') {
                        if (len == 9) {
                            return -1;
                        }
                        if (len > 10 && isDigit(at(10))) {
                            return 8;
                        }
                        return 10;
                    }
                    return 8;
                }
                return 10;
            }
            if (at(4) == 'W') {
                int idx = 7;
                for (; idx < len; ++idx) {
                    if (!isDigit(at(idx))) {
                        break;
                    }
                }
                if (idx < 9) {
                    return idx;
                }
                return idx % 2 == 0 ? 7 : 8;
            }
            return 8;
        }

        /** {@code parse_isoformat_date(dtstr, len)} — {@code len} 은 size_t 라 -1 은 아주 큰 값이다. */
        private int parseDate(long dateLen) {
            int p = 0;
            digitsValue = 0;
            p = parseDigits(p, 4);
            if (p < 0) {
                return -1;
            }
            year = digitsValue;
            boolean usesSeparator = at(p) == '-';
            if (usesSeparator) {
                ++p;
            }
            if (at(p) == 'W') {
                p++;
                digitsValue = 0;
                p = parseDigits(p, 2);
                if (p < 0) {
                    return -3;
                }
                int isoWeek = digitsValue;
                int isoDay;
                if (dateLen < 0 || p < dateLen) {
                    if (usesSeparator && at(p++) != '-') {
                        return -2;
                    }
                    digitsValue = 0;
                    p = parseDigits(p, 1);
                    if (p < 0) {
                        return -4;
                    }
                    isoDay = digitsValue;
                } else {
                    isoDay = 1;
                }
                int rv = isoToYmd(year, isoWeek, isoDay);
                return rv != 0 ? -3 + rv : 0;
            }
            digitsValue = 0;
            p = parseDigits(p, 2);
            if (p < 0) {
                return -1;
            }
            month = digitsValue;
            if (usesSeparator && at(p++) != '-') {
                return -2;
            }
            digitsValue = 0;
            p = parseDigits(p, 2);
            if (p < 0) {
                return -1;
            }
            day = digitsValue;
            return 0;
        }

        /** {@code iso_to_ymd}. */
        private int isoToYmd(int isoYear, int isoWeek, int isoDay) {
            if (isoYear < 1 || isoYear > 9999) {
                return -4;
            }
            LocalDate jan1 = LocalDate.of(isoYear, 1, 1);
            int firstWeekday = jan1.getDayOfWeek().getValue() - 1; // 0 = 월요일
            if (isoWeek <= 0 || isoWeek >= 53) {
                boolean outOfRange = true;
                if (isoWeek == 53 && (firstWeekday == 3 || (firstWeekday == 2 && jan1.isLeapYear()))) {
                    outOfRange = false;
                }
                if (outOfRange) {
                    return -2;
                }
            }
            if (isoDay <= 0 || isoDay >= 8) {
                return -3;
            }
            // iso_week1_monday
            LocalDate week1Monday = jan1.minusDays(firstWeekday);
            if (firstWeekday > 3) {
                week1Monday = week1Monday.plusDays(7);
            }
            LocalDate d = week1Monday.plusDays((isoWeek - 1) * 7L + isoDay - 1);
            year = d.getYear(); // 10000 이 될 수 있다 — check_date_args 가 거른다
            month = d.getMonthValue();
            day = d.getDayOfMonth();
            return 0;
        }

        /** {@code parse_isoformat_time(dtstr, dtlen)} — 0: 시간대 없음, 1: 있음, 음수: 실패. */
        private int parseTime(int p, int dtlen) {
            int pEnd = p + dtlen;
            int tzinfoPos = p;
            do {
                int c = at(tzinfoPos);
                if (c == 'Z' || c == '+' || c == '-') {
                    break;
                }
            } while (++tzinfoPos < pEnd);

            int[] t = new int[4];
            int rv = parseHhMmSsFf(p, tzinfoPos, t);
            hour = t[0];
            minute = t[1];
            second = t[2];
            microsecond = t[3];
            if (rv < 0) {
                return rv;
            } else if (tzinfoPos == pEnd) {
                return rv == 1 ? -5 : 0;
            }
            if (at(tzinfoPos) == 'Z') {
                tzoffset = 0;
                tzusec = 0;
                return at(tzinfoPos + 1) != 0 ? -5 : 1;
            }
            int tzsign = at(tzinfoPos) == '-' ? -1 : 1;
            tzinfoPos++;
            int[] tz = new int[4];
            rv = parseHhMmSsFf(tzinfoPos, pEnd, tz);
            tzoffset = tzsign * (tz[0] * 3600 + tz[1] * 60 + tz[2]);
            tzusec = tz[3] * tzsign;
            return rv != 0 ? -5 : 1;
        }

        /** {@code parse_hh_mm_ss_ff(tstr, tstr_end)} — out: hour, minute, second, microsecond. */
        private int parseHhMmSsFf(int p, int pEnd, int[] out) {
            Arrays.fill(out, 0);
            boolean hasSeparator = true;
            for (int i = 0; i < 3; ++i) {
                digitsValue = 0;
                p = parseDigits(p, 2);
                if (p < 0) {
                    return -3;
                }
                out[i] = digitsValue;
                int c = at(p++);
                if (i == 0) {
                    hasSeparator = c == ':';
                }
                if (p >= pEnd) {
                    return c != 0 ? 1 : 0;
                } else if (hasSeparator && c == ':') {
                    continue;
                } else if (c == '.' || c == ',') {
                    break;
                } else if (!hasSeparator) {
                    --p;
                } else {
                    return -4;
                }
            }
            int lenRemains = pEnd - p;
            int toParse = Math.min(lenRemains, 6);
            digitsValue = 0;
            p = parseDigits(p, toParse);
            if (p < 0) {
                return -3;
            }
            out[3] = digitsValue;
            if (toParse < 6) {
                out[3] *= CORRECTION[toParse - 1];
            }
            while (isDigit(at(p))) {
                ++p;
            }
            return at(p) != 0 ? 1 : 0;
        }
    }
}
