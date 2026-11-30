package com.dundunjigi.be.repository;

import com.dundunjigi.be.domain.user.User;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UserRepository extends JpaRepository<User, UUID> {}
