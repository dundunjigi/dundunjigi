package com.dundunjigi.be.service.medication;

import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.validation.PydanticDate;
import com.dundunjigi.be.core.validation.PydanticInt;
import com.dundunjigi.be.domain.medication.DrugName;
import java.math.BigDecimal;
import java.time.LocalDate;
import tools.jackson.databind.JsonNode;

/**
 * PATCH /medications/{recordId} 요청 — <b>정정 전용</b>. 정본 schemas/medication.py::MedicationCorrectRequest (extra="forbid").
 *
 * <p>전부 선택 항목이지만 하나는 보내야 하고(빈 몸통 · 전부 null 은 422), 약을 바꾸면 용량도 같이 보내야 한다(약마다
 * 승인 용량 사다리가 다르다). 명시 null 은 생략과 같다.
 *
 * @param effectiveFrom 그 행의 구간 시작일 — POST 의 startedAt(전체 투약 시작일)과 다르다.
 */
public record MedicationCorrectRequest(DrugName drug, BigDecimal doseMg, Integer injectionCount, LocalDate effectiveFrom) {

    public static MedicationCorrectRequest from(JsonNode node) {
        BodyReader body = BodyReader.of(node, "drugName", "doseMg", "injectionCount", "effectiveFrom");
        JsonNode drug = body.present("drugName");
        JsonNode dose = body.present("doseMg");
        JsonNode effectiveFrom = body.present("effectiveFrom");
        MedicationCorrectRequest r = new MedicationCorrectRequest(
                drug == null ? null : MedicationRegisterRequest.drug(drug, "drugName"),
                dose == null ? null : MedicationRegisterRequest.dose(dose),
                injectionCount(body.present("injectionCount")),
                effectiveFrom == null ? null : PydanticDate.parse(effectiveFrom, "effectiveFrom"));
        if (r.drug == null && r.doseMg == null && r.injectionCount == null && r.effectiveFrom == null) {
            throw new RequestValidationError("body", "at_least_one"); // "고칠 필드를 하나 이상 보내야 합니다."
        }
        if (r.drug != null && r.doseMg == null) {
            throw new RequestValidationError("body", "drug_needs_dose");
        }
        return r;
    }

    /** {@code int = Field(ge=1)} (lax). int 범위를 넘으면 422 — Python 은 받아서 DB 에서 500 이 난다 (의도된 차이). */
    private static Integer injectionCount(JsonNode node) {
        Integer v = PydanticInt.parse(node, "injectionCount");
        if (v != null && v < 1) {
            throw new RequestValidationError("injectionCount", "range");
        }
        return v;
    }
}
