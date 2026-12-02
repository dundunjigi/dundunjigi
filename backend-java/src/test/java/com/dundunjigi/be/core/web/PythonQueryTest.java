package com.dundunjigi.be.core.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 기대값은 Python 3 {@code urllib.parse.unquote(s, 'utf-8', 'replace')} · {@code parse_qsl} 로 뽑았다. */
class PythonQueryTest {

    // 계약 테스트가 보내지 못하는 모양(JDK URI 가 거부하는 잘못된 %XX)을 여기서 본다
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
        "%2G%EB%B0%A5|%2G밥",
        "%EA%B9a%80|�a�",
        "%|%",
        "%%41|%A",
        "%e2%82%ac|€",
        "%F0%9F%98|�",
        "100%|100%",
    })
    void unquote_like_python(String raw, String expected) {
        assertThat(PythonQuery.unquote(raw)).isEqualTo(expected);
    }

    @Test
    void parse_like_starlette() {
        PythonQuery q = PythonQuery.parse("q=1;limit=2&&q=&limit&a+b=c+d");
        assertThat(q.get("q")).contains(""); // 마지막 값
        assertThat(q.get("limit")).contains("");
        assertThat(q.get("a b")).contains("c d");
        assertThat(q.get("x")).isEmpty();
        assertThat(PythonQuery.parse(null).get("q")).isEmpty();
    }
}
