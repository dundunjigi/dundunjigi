package com.dundunjigi.be.api.medication;

import com.dundunjigi.be.core.auth.CurrentUserId;
import com.dundunjigi.be.core.error.RequestValidationError;
import com.dundunjigi.be.core.response.ApiResponse;
import com.dundunjigi.be.core.validation.PydanticUuidString;
import com.dundunjigi.be.service.medication.DoseEventsView;
import com.dundunjigi.be.service.medication.MedicationCorrectRequest;
import com.dundunjigi.be.service.medication.MedicationCorrectedView;
import com.dundunjigi.be.service.medication.MedicationRegisterRequest;
import com.dundunjigi.be.service.medication.MedicationService;
import com.dundunjigi.be.service.medication.MedicationStateView;
import java.util.UUID;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/**
 * 투약 공개 API. 정본 backend/app/api/v1/endpoints/medications.py.
 *
 * <p>검증 순서는 FastAPI 와 같다: JSON 문법(422, JsonBodyFilter) → X-User-Id(401) → 경로 · 본문(422) → 사용자(404) → 도메인.
 * 본문은 노드로 받아 pydantic 처럼 직접 읽는다 ({@code MedicationRegisterRequest.from}) — camelCase · snake_case 를 다 받고
 * Decimal · date 를 pydantic lax 규칙으로 읽어야 해서 Jackson 바인딩으로는 낼 수 없다.
 */
@RestController
@RequestMapping("/api/v1")
public class MedicationController {

    private final MedicationService medications;

    public MedicationController(MedicationService medications) {
        this.medications = medications;
    }

    /** 투약 등록. 201 이 아니라 200 이다 (Python 기본값). 정정은 PATCH — 같은 날 다시 바꾸면 409. */
    @PostMapping("/medications")
    public ApiResponse<MedicationStateView> register(@CurrentUserId UUID userId, @RequestBody JsonNode body) {
        return ApiResponse.ok(medications.register(userId, MedicationRegisterRequest.from(body)));
    }

    /** 정정 전용 — 있는 행을 고친다. 없는 id · 남의 id 는 같은 404 NOT_FOUND. */
    @PatchMapping("/medications/{recordId}")
    public ApiResponse<MedicationCorrectedView> correct(@CurrentUserId UUID userId, @PathVariable String recordId,
                                                        @RequestBody JsonNode body) {
        UUID id = PydanticUuidString.parse(recordId).orElse(null);
        MedicationCorrectRequest request = MedicationCorrectRequest.from(body);
        if (id == null) {
            throw new RequestValidationError("recordId", "uuid_parsing");
        }
        return ApiResponse.ok(medications.correct(userId, id, request));
    }

    /** 현재 투약 · 단계 · 회차 · D-day. 매번 오늘 기준으로 다시 판정한다. 미등록은 409 STAGE_NOT_SET. */
    @GetMapping("/medications/current")
    public ApiResponse<MedicationStateView> current(@CurrentUserId UUID userId) {
        return ApiResponse.ok(medications.current(userId));
    }

    /** 용량 변경 이력, 오래된 순. 기록이 없어도 200 + 빈 목록. */
    @GetMapping("/medications/dose-events")
    public ApiResponse<DoseEventsView> doseEvents(@CurrentUserId UUID userId) {
        return ApiResponse.ok(medications.doseEvents(userId));
    }
}
