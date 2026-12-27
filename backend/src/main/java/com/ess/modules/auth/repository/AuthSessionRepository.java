package com.ess.modules.auth.repository;

import com.ess.modules.auth.entity.AuthSession;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Optional;

public interface AuthSessionRepository extends JpaRepository<AuthSession, String> {
    @Query("SELECT s FROM AuthSession s JOIN FETCH s.user u JOIN FETCH u.role WHERE s.id = :id")
    Optional<AuthSession> findActiveCandidate(@Param("id") String id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT s FROM AuthSession s WHERE s.id = :id AND s.user.id = :userId")
    Optional<AuthSession> findForUpdate(@Param("id") String id, @Param("userId") Long userId);

    @Modifying
    @Query("DELETE FROM AuthSession s WHERE s.user.id = :userId")
    int revokeForUser(@Param("userId") Long userId);

    @Modifying
    @Query("DELETE FROM AuthSession s")
    int revokeAll();

    @Modifying
    @Query("DELETE FROM AuthSession s WHERE s.expiresAt <= :cutoff")
    int removeExpired(@Param("cutoff") LocalDateTime cutoff);
}

