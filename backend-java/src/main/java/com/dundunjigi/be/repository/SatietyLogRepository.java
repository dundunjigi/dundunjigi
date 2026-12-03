package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.SatietyLog;
import java.util.UUID;
import org.springframework.data.repository.Repository;

public interface SatietyLogRepository extends Repository<SatietyLog, UUID> {

    SatietyLog save(SatietyLog entity);
}
