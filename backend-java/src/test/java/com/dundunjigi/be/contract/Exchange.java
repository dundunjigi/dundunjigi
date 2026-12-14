package com.dundunjigi.be.contract;

import tools.jackson.databind.JsonNode;

/**
 * 같은 요청에 대한 양쪽 응답. 비교는 {@link ContractTest#both} 가 이미 끝냈다.
 *
 * <p>id 처럼 쪽마다 값이 다른 것은 {@link #capture} 로 꺼내 다음 요청의 {@code {name}} 자리에 넣는다.
 */
public record Exchange(Response python, Response java) {

    /**
     * @param body JSON 본문. 빈 본문은 {@code NullNode}, JSON 이 아닌 본문(HTML 오류 페이지 등)은 원문을 담은 문자열 노드.
     * @param raw  받은 본문 원문 — 실패 메시지용
     */
    public record Response(int status, JsonNode body, String raw) {}

    /** 쪽마다 따로 꺼낸 값. */
    public record Pair(String python, String java) {}

    /** JSON Pointer(예: {@code /data/userId}) 값을 쪽마다 꺼낸다. 어느 쪽이든 값이 없으면 실패. */
    public Pair capture(String pointer) {
        return new Pair(valueAt(python, "python", pointer), valueAt(java, "java", pointer));
    }

    /** {@link #capture(String)} 한 값을 {@code vars} 에 {@code name} 으로 넣는다. */
    public Exchange capture(ContractTest.Vars vars, String name, String pointer) {
        Pair pair = capture(pointer);
        vars.put(name, pair.python(), pair.java());
        return this;
    }

    private static String valueAt(Response response, String side, String pointer) {
        JsonNode node = response.body().at(pointer);
        if (!node.isValueNode() || node.isNull()) {
            throw new AssertionError(side + " 응답에 " + pointer + " 값이 없다: " + response.raw());
        }
        return node.asString();
    }
}
