package com.dundunjigi.be.service.medication;

import com.dundunjigi.be.domain.MedicationStage;
import com.dundunjigi.be.domain.medication.DrugName;
import java.time.LocalDate;
import java.util.UUID;

/**
 * POST /medications 응답 · GET /medications/current 응답 — 명세의 같은 14필드. 정본 schemas/medication.py 의
 * MedicationRegisterResponse · CurrentMedicationResponse.
 *
 * <p>조회에서는 {@code doseChanged} · {@code stageChanged} 가 늘 false, {@code doseEvent} 가 늘 null 이다 (쓰기 결과 자리).
 * {@code effectiveFrom} 은 없다 — 현재 용량으로 바꾼 날은 dose-events 에 있다.
 *
 * @param doseMg Python 은 float 로 낸다 ({@code 1.0} · {@code 0.25}) — Decimal 이면 문자열로 나간다.
 * @param decidedAt 판정 시각, KST 오프셋 ISO 문자열 (KstDatetime).
 */
public record MedicationStateView(UUID medicationId, DrugName drugName, double doseMg, LocalDate startedAt, int doseCount,
                                  LocalDate nextDoseDate, int daysUntilNextDose, MedicationStage stage, String stageReason,
                                  String ruleVersion, boolean doseChanged, DoseEventView doseEvent, boolean stageChanged,
                                  String decidedAt) {}
