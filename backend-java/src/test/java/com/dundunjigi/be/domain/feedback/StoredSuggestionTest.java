package com.dundunjigi.be.domain.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class StoredSuggestionTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void keeps_only_entries_with_name_and_advice() {
        var parsed = StoredSuggestion.parseAll(JSON.readTree("""
                [{"foodName":"soup","advice":"a","candidateFoodRefId":"X"},
                 "broken", null, 3, [],
                 {"foodName":"","advice":"a"}, {"foodName":"n","advice":""},
                 {"foodName":1,"advice":"a"}, {"foodName":"n"},
                 {"foodName":" ","advice":" ","candidateFoodRefId":7}]
                """));
        assertThat(parsed).containsExactly(
                new StoredSuggestion("soup", "a", "X"), new StoredSuggestion(" ", " ", null));
    }

    @Test
    void non_array_is_empty() {
        assertThat(StoredSuggestion.parseAll(null)).isEmpty();
        assertThat(StoredSuggestion.parseAll(JSON.readTree("{\"foodName\":\"n\",\"advice\":\"a\"}"))).isEmpty();
    }
}
