package com.dundunjigi.be.service.medication;

import com.dundunjigi.be.domain.medication.DoseDirection;
import java.time.LocalDate;
import java.util.UUID;

/**
 * 용량 변경 1건 = {@code medication_records} 행 하나. 정본 schemas/medication.py::DoseEvent.
 *
 * @param doseEventId 그 행의 id
 * @param effectiveFrom 이 용량으로 바꾼 날
 */
public record DoseEventView(UUID doseEventId, double doseMg, DoseDirection direction, LocalDate effectiveFrom) {}
