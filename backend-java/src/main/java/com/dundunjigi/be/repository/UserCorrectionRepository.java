package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.meal.UserCorrection;
import java.util.UUID;
import org.springframework.data.repository.Repository;

public interface UserCorrectionRepository extends Repository<UserCorrection, UUID> {

    UserCorrection save(UserCorrection entity);
}
