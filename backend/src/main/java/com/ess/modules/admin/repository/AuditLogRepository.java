package com.ess.modules.admin.repository;

import com.ess.modules.admin.entity.AuditLog;
import org.springframework.data.domain.Sort;
import org.springframework.data.repository.Repository;

import java.util.List;
import java.util.Optional;

public interface AuditLogRepository extends Repository<AuditLog, Long>, AuditLogQueryRepository {

    AuditLog save(AuditLog entity);

    Optional<AuditLog> findById(Long id);

    List<AuditLog> findAll();

    List<AuditLog> findAll(Sort sort);

    long count();
}
