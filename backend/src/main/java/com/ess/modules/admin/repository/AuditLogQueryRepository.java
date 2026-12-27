package com.ess.modules.admin.repository;

import com.ess.modules.admin.entity.AuditLog;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import java.util.List;

public interface AuditLogQueryRepository {

    List<AuditLog> findAll(Specification<AuditLog> spec, Sort sort);

    Page<AuditLog> findAll(Specification<AuditLog> spec, Pageable pageable);
}
