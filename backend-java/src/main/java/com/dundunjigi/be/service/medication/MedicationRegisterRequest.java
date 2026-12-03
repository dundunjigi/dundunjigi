package com.dundunjigi.be.service.medication;

import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.validation.BodyReader;
import com.dundunjigi.be.core.validation.PydanticDate;
import com.dundunjigi.be.core.validation.PydanticDecimal;
import com.dundunjigi.be.domain.medication.DrugName;
import java.math.BigDecimal;
import java.time.LocalDate;
import tools.jackson.databind.JsonNode;

/**
 * POST /medications 요청. 정본 backend/app/schemas/medication.py::MedicationRegisterRequest (extra="forbid").
 *
 * <p>단계(stage)는 받지 않는다 — 서버가 용량으로 판정한다.
 *
 * @param startedAt <b>전체 투약 시작일</b>. 이번에 맞은 날이 아니다. 생략(또는 null)은 "건드리지 마라" — 첫 등록일 때만 오늘.
 */
public record MedicationRegisterRequest(DrugName drug, BigDecimal doseMg, LocalDate startedAt) {

    /** 컬럼이 Numeric(6,3) 이라 자릿수를 안 막으면 저장하며 반올림된다. */
    static final BigDecimal DOSE_MAX = new BigDecimal("999.999");
    static final int DOSE_PLACES = 3;

    /** 본문 노드를 pydantic 처럼 읽는다. 검증 실패는 422 — 사용자 확인(404)보다 먼저다. */
    public static MedicationRegisterRequest from(JsonNode node) {
        BodyReader body = BodyReader.of(node, "drugName", "doseMg", "startedAt");
        JsonNode drug = body.get("drugName");
        JsonNode dose = body.get("doseMg");
        if (drug == null || drug.isNull()) {
            throw new RequestValidationError("drugName", "required");
        }
        if (dose == null || dose.isNull()) {
            throw new RequestValidationError("doseMg", "required");
        }
        JsonNode started = body.present("startedAt");
        return new MedicationRegisterRequest(
                MedicationRegisterRequest.drug(drug, "drugName"),
                dose(dose),
                started == null ? null : PydanticDate.parse(started, "startedAt"));
    }

    /** {@code Decimal = Field(gt=0, le=999.999, decimal_places=3)}. */
    static BigDecimal dose(JsonNode node) {
        return PydanticDecimal.check(PydanticDecimal.parse(node, "doseMg"), "doseMg", BigDecimal.ZERO, DOSE_MAX,
                DOSE_PLACES);
    }

    /** {@code DrugName} — 문자열이고 값이 글자 그대로 같아야 한다 (Python str Enum). */
    static DrugName drug(JsonNode node, String field) {
        if (!node.isString()) {
            throw new RequestValidationError(field, "enum");
        }
        return DrugName.fromValue(node.asString()).orElseThrow(() -> new RequestValidationError(field, "enum"));
    }
}
