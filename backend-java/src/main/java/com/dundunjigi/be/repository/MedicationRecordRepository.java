package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.medication.MedicationRecord;
import java.util.UUID;
import org.springframework.data.repository.Repository;

/** 읽기만 (M2a). 현재 행 = effective_to IS NULL (부분 UNIQUE 로 사용자당 하나). */
public interface MedicationRecordRepository extends Repository<MedicationRecord, UUID> {
    boolean existsByUserIdAndEffectiveToIsNull(UUID userId);
}
