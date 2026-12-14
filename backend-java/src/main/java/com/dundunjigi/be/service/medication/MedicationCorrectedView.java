package com.dundunjigi.be.service.medication;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.medication.DrugName;
import java.time.LocalDate;
import java.util.UUID;

/**
 * PATCH /medications/{recordId} 응답 — 명세의 10필드, 고친 행 자체. 정본 schemas/medication.py::MedicationCorrectResponse.
 * POST 응답과 다르다: 정정은 용량을 바꾼 사건이 아니라 doseChanged · doseEvent 가 없다.
 *
 * @param effectiveTo 그 구간이 끝난 날. 현재 구간이면 null
 * @param stageChanged 정정으로 단계 판정이 달라졌는가 — 캐스케이드로 다른 행이 바뀐 것도 센다
 */
public record MedicationCorrectedView(UUID recordId, DrugName drugName, double doseMg, int injectionCount,
                                      LocalDate effectiveFrom, LocalDate effectiveTo, MedicationStage stage,
                                      String stageReason, boolean stageChanged, String ruleVersion) {}
