package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.medication.MedicationSnapshot;
import java.util.UUID;
import org.springframework.data.repository.Repository;

public interface MedicationSnapshotRepository extends Repository<MedicationSnapshot, UUID> {

    MedicationSnapshot save(MedicationSnapshot snapshot);
}
