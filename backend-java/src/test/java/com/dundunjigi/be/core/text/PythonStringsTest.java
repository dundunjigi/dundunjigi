package com.dundunjigi.be.core.text;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;

class PythonStringsTest {

    /** Python {@code [hex(c) for c in range(0x110000) if chr(c).isspace()]} 결과 그대로. */
    private static final List<Integer> PYTHON_SPACES = List.of(
            0x9, 0xa, 0xb, 0xc, 0xd, 0x1c, 0x1d, 0x1e, 0x1f, 0x20, 0x85, 0xa0, 0x1680,
            0x2000, 0x2001, 0x2002, 0x2003, 0x2004, 0x2005, 0x2006, 0x2007, 0x2008, 0x2009, 0x200a,
            0x2028, 0x2029, 0x202f, 0x205f, 0x3000);

    @Test
    void isSpaceMatchesPythonIsspaceOverAllCodePoints() {
        List<Integer> java = IntStream.range(0, 0x110000).filter(PythonStrings::isSpace).boxed().toList();
        assertThat(java).isEqualTo(PYTHON_SPACES);
    }

    @Test
    void stripRemovesPythonSpacesOnBothEnds() {
        assertThat(PythonStrings.strip(" \t김밥 　")).isEqualTo("김밥");
        assertThat(PythonStrings.strip("\u001c3 ")).isEqualTo("3");
        assertThat(PythonStrings.strip("a b")).isEqualTo("a b");
        assertThat(PythonStrings.strip(" ")).isEmpty();
        assertThat(PythonStrings.strip("​3")).isEqualTo("​3"); // zero-width space 는 공백이 아니다
        assertThat(PythonStrings.strip("😀 ")).isEqualTo("😀");
    }
}
