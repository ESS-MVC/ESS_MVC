package com.ess.modules.admin.repository;

import com.ess.modules.admin.entity.AuditLog;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.TypedQuery;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.CriteriaQuery;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.data.jpa.repository.query.QueryUtils;

import java.util.List;

public class AuditLogQueryRepositoryImpl implements AuditLogQueryRepository {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public List<AuditLog> findAll(Specification<AuditLog> spec, Sort sort) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<AuditLog> query = cb.createQuery(AuditLog.class);
        Root<AuditLog> root = query.from(AuditLog.class);

        applySpecification(spec, root, query, cb);
        if (sort != null && sort.isSorted()) {
            query.orderBy(QueryUtils.toOrders(sort, root, cb));
        }
        return entityManager.createQuery(query).getResultList();
    }

    @Override
    public Page<AuditLog> findAll(Specification<AuditLog> spec, Pageable pageable) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<AuditLog> query = cb.createQuery(AuditLog.class);
        Root<AuditLog> root = query.from(AuditLog.class);

        applySpecification(spec, root, query, cb);
        if (pageable != null && pageable.getSort().isSorted()) {
            query.orderBy(QueryUtils.toOrders(pageable.getSort(), root, cb));
        }

        TypedQuery<AuditLog> typedQuery = entityManager.createQuery(query);
        if (pageable != null && pageable.isPaged()) {
            typedQuery.setFirstResult((int) pageable.getOffset());
            typedQuery.setMaxResults(pageable.getPageSize());
        }
        List<AuditLog> content = typedQuery.getResultList();

        long total = countMatching(spec);
        return new PageImpl<>(content, pageable != null ? pageable : Pageable.unpaged(), total);
    }

    private long countMatching(Specification<AuditLog> spec) {
        CriteriaBuilder cb = entityManager.getCriteriaBuilder();
        CriteriaQuery<Long> countQuery = cb.createQuery(Long.class);
        Root<AuditLog> root = countQuery.from(AuditLog.class);
        countQuery.select(cb.count(root));

        if (spec != null) {
            Predicate predicate = spec.toPredicate(root, countQuery, cb);
            if (predicate != null) {
                countQuery.where(predicate);
            }
        }
        Long count = entityManager.createQuery(countQuery).getSingleResult();
        return count != null ? count : 0L;
    }

    private void applySpecification(
            Specification<AuditLog> spec,
            Root<AuditLog> root,
            CriteriaQuery<AuditLog> query,
            CriteriaBuilder cb
    ) {
        if (spec != null) {
            Predicate predicate = spec.toPredicate(root, query, cb);
            if (predicate != null) {
                query.where(predicate);
            }
        }
    }
}
