package com.dundunjigi.be.domain.medication;

import com.fasterxml.jackson.annotation.JsonValue;
import java.util.Optional;

/**
 * 지원 약물. 정본 backend/app/models/enums.py::DrugName.
 *
 * <p><b>DB native ENUM 이 아니다</b> — {@code medication_records.drug_name} 은 VARCHAR 이고 {@link #value()} 가 그대로
 * 저장된다. API 경계에서 값 집합을 막으려고 두는 것이라, 약물을 추가하려면 여기와 {@link MedicationRules#DOSE_LADDERS}
 * 두 곳을 고친다 (Python 과 같은 PR 에서).
 *
 * <p><b>JSON 값은 한글이다</b> — FE 가 {@code "위고비"} 로 보내고 받는다. 상수 이름(영문)은 내부 코드용이다.
 * {@code @JsonValue} 가 있어 전역 {@code StrictEnumDeserializer} 도 상수 이름이 아니라 이 값으로 읽는다.
 */
public enum DrugName {
    WEGOVY("위고비"),
    MOUNJARO("마운자로");

    private final String value;

    DrugName(String value) {
        this.value = value;
    }

    /** JSON · DB 에 쓰는 값. */
    @JsonValue
    public String value() {
        return value;
    }

    /** 값과 글자 그대로 같은 약물. 대소문자 · 공백 변형은 받지 않는다 (Python str Enum). */
    public static Optional<DrugName> fromValue(String value) {
        for (DrugName d : values()) {
            if (d.value.equals(value)) {
                return Optional.of(d);
            }
        }
        return Optional.empty();
    }
}
