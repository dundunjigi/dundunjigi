package com.dundunjigi.be.service.userstate;

import com.dundunjigi.be.core.validation.PydanticInt;
import com.dundunjigi.be.domain.user.GiSeverity;
import com.dundunjigi.be.domain.user.GiSymptomCode;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonSetter;
import com.fasterxml.jackson.annotation.Nulls;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;
import tools.jackson.databind.JsonNode;

/**
 * POST /user-states 요청. 정본 backend/app/schemas/user_state.py::UserStateCreateRequest — 모르는 필드는 422
 * (spring.jackson fail-on-unknown-properties, 증상 항목 안도 같다).
 *
 * <p>record 가 아니라 필드 클래스다: giSymptoms 의 "생략 → []" 와 "명시 null → 422" 를 가르려면 생략일 때 기본값이
 * 남아 있어야 한다. record(생성자)에서는 Jackson 이 생략도 null 로 채우며 Nulls.FAIL 을 태워 생략까지 422 가 된다
 * (UserStatesContractTest.weight_only).
 */
public final class UserStateCreateRequest {

    @JsonProperty
    @NotNull @DecimalMin(value = "0", inclusive = false) @DecimalMax("500")
    private BigDecimal weightKg;

    /**
     * 없음=1 … 매우 강함=5. 노드 그대로 받아 {@link PydanticInt} 가 pydantic lax int 처럼 읽는다 — 3.0 · "3" · " 3 " ·
     * true(=1) 는 받고 2.5 는 거부한다. Jackson int/BigDecimal 로는 이 조합을 낼 수 없다.
     */
    @JsonProperty
    private JsonNode appetiteLevel;

    /** "증상 없음" 은 [] 하나로만. 생략하면 [], 명시 null 은 422. */
    @JsonProperty
    @JsonSetter(nulls = Nulls.FAIL)
    private List<@NotNull @Valid Symptom> giSymptoms = List.of();

    @JsonProperty
    private String note;

    /** 노드 그대로 받아 {@link RecordedAtParser} 가 pydantic AwareDatetime 처럼 읽는다. 없으면 서버 now. */
    @JsonProperty
    private JsonNode recordedAt;

    public BigDecimal weightKg() { return weightKg; }
    public JsonNode appetiteLevel() { return appetiteLevel; }
    public List<Symptom> giSymptoms() { return giSymptoms; }
    public String note() { return note; }
    public JsonNode recordedAt() { return recordedAt; }

    /** 증상 하나. 증상마다 강도를 따로 받는다. */
    public record Symptom(@NotNull GiSymptomCode code, @NotNull GiSeverity severity) {}
}
