package com.ess.modules.auth.repository;

import com.ess.modules.auth.entity.Role;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

import java.util.Optional;

public interface RoleRepository extends JpaRepository<Role, Long> {

    Optional<Role> findByRoleName(String roleName);

    /** Seeded ROLE_ADMIN is stable; serializes Admin account identifier mutations across instances. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT r FROM Role r WHERE r.roleName = 'ROLE_ADMIN'")
    Optional<Role> lockAccountIdentifierNamespace();
}

