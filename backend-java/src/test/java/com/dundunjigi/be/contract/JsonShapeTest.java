package com.dundunjigi.be.contract;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.NullNode;
import tools.jackson.databind.node.StringNode;

class JsonShapeTest {

    private final JsonMapper json = JsonMapper.builder().build();

    private List<String> diff(String a, String b) {
        return JsonShape.compare(json.readTree(a), json.readTree(b));
    }

    @Test
    void numbers_compare_by_value() {
        assertThat(diff("{\"a\":70.0}", "{\"a\":70}")).isEmpty();
        assertThat(diff("{\"a\":70.5}", "{\"a\":70}")).isNotEmpty();
    }

    @Test
    void uuids_compare_by_shape() {
        assertThat(diff("{\"id\":\"8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f\"}", "{\"id\":\"00000000-0000-4000-8000-000000000000\"}")).isEmpty();
        assertThat(diff("{\"id\":\"8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f\"}", "{\"id\":\"not-a-uuid\"}")).isNotEmpty();
    }

    @Test
    void strings_holding_uuids_compare_with_uuids_masked() {
        assertThat(diff("{\"u\":\"/media/meals/8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f.jpg\"}",
                "{\"u\":\"/media/meals/00000000-0000-4000-8000-000000000000.jpg\"}")).isEmpty();
        assertThat(diff("{\"m\":\"meal 8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f 를 찾을 수 없습니다.\"}",
                "{\"m\":\"meal 00000000-0000-4000-8000-000000000000 를 찾을 수 없습니다.\"}")).isEmpty();
        // UUID 바깥이 다르면 차이
        assertThat(diff("{\"u\":\"/media/meals/8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f.jpg\"}",
                "{\"u\":\"/media/meals/00000000-0000-4000-8000-000000000000.png\"}")).isNotEmpty();
        // UUID 개수가 다르면 차이
        assertThat(diff("{\"m\":\"8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f, 8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f\"}",
                "{\"m\":\"00000000-0000-4000-8000-000000000000\"}")).isNotEmpty();
        // 한쪽만 UUID 를 품으면 차이
        assertThat(diff("{\"u\":\"/media/meals/8b6f0c1e-1d2a-4c3b-9e8f-0a1b2c3d4e5f.jpg\"}",
                "{\"u\":\"/media/meals/<uuid>.jpg\"}")).isNotEmpty();
    }

    @Test
    void timestamps_compare_by_format_signature() {
        assertThat(diff("{\"t\":\"2026-11-30T16:00:00.123456+09:00\"}", "{\"t\":\"2026-11-29T01:02:03.000001+09:00\"}")).isEmpty();
        assertThat(diff("{\"t\":\"2026-11-30T16:00:00.123456+09:00\"}", "{\"t\":\"2026-11-30T16:00:00.123+09:00\"}")).isNotEmpty();
        assertThat(diff("{\"t\":\"2026-11-30T07:00:00Z\"}", "{\"t\":\"2026-11-30T07:00:00+00:00\"}")).isNotEmpty();
    }

    @Test
    void other_strings_must_match() {
        assertThat(diff("{\"m\":\"a\"}", "{\"m\":\"b\"}")).isNotEmpty();
    }

    @Test
    void missing_key_is_a_difference() {
        assertThat(diff("{\"a\":1,\"b\":null}", "{\"a\":1}")).isNotEmpty();
    }

    @Test
    void types_and_array_lengths_must_match() {
        assertThat(diff("{\"a\":\"1\"}", "{\"a\":1}")).isNotEmpty();
        assertThat(diff("{\"a\":null}", "{\"a\":0}")).isNotEmpty();
        assertThat(diff("{\"a\":true}", "{\"a\":false}")).isNotEmpty();
        assertThat(diff("[1,2]", "[1]")).isNotEmpty();
    }

    @Test
    void difference_names_the_json_path() {
        assertThat(diff("{\"data\":{\"items\":[{\"w\":1}]}}", "{\"data\":{\"items\":[{\"w\":2}]}}"))
                .singleElement().asString().startsWith("$.data.items[0].w");
    }

    @Test
    void non_json_bodies_compare_as_text() {
        // ContractTest 는 JSON 이 아닌 본문을 문자열 노드로, 빈 본문을 NullNode 로 둔다.
        assertThat(JsonShape.compare(StringNode.valueOf("<html>a</html>"), StringNode.valueOf("<html>b</html>"))).isNotEmpty();
        assertThat(JsonShape.compare(NullNode.getInstance(), NullNode.getInstance())).isEmpty();
        assertThat(JsonShape.compare(NullNode.getInstance(), json.readTree("{}"))).isNotEmpty();
    }
}
