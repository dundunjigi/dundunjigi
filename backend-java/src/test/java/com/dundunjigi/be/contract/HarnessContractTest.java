package com.dundunjigi.be.contract;

import java.util.Map;
import org.junit.jupiter.api.Test;

/** 하네스 자체 점검 — 이미 같은 응답을 내는 경로로 양쪽 연결 · 비교가 도는지 본다. */
class HarnessContractTest extends ContractTest {

    @Test
    void unknown_path_is_the_same() {
        both("GET", "/api/v1/__nope__", Map.of(), null);
    }

    @Test
    void health_shape_is_the_same() {
        both("GET", "/health", Map.of(), null);
    }
}
