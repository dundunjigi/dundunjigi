package com.dundunjigi.be.service.userstate;

import com.dundunjigi.be.domain.user.GiSymptom;
import java.util.List;
import java.util.UUID;

/**
 * POST /user-states 응답 · GET /user-states/latest 응답. 정본 schemas/user_state.py::UserStateResponse.
 *
 * @param weightChangeKg 이번 체중 − 지난주 비교 대상 체중. 비교 대상이 없으면 null (0 이 아니다).
 * @param weightChangeBaseline 지금은 항상 "LAST_WEEK" — 비교 대상이 없어도 같다 (D4).
 * @param recordedAt KST 오프셋 ISO 문자열 (KstDatetime).
 */
public record UserStateView(UUID userStateId, Double weightKg, Double weightChangeKg, String weightChangeBaseline,
                            Integer appetiteLevel, List<GiSymptom> giSymptoms, String note, String recordedAt) {}
