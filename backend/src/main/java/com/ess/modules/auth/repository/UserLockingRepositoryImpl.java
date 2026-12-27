package com.ess.modules.auth.repository;

import com.ess.modules.auth.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.NoResultException;
import jakarta.persistence.PersistenceContext;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;

@Transactional(propagation = Propagation.MANDATORY)
class UserLockingRepositoryImpl implements UserLockingRepository {

    @PersistenceContext
    private EntityManager entityManager;

    @Override
    public Optional<User> findByIdForUpdate(Long id) {
        return readCurrentUnderLock("u.id = :value", id);
    }

    @Override
    public Optional<User> findByUsernameForUpdate(String username) {
        return readCurrentUnderLock("u.username = :value", username);
    }

    @Override
    public Optional<User> findByUsernameOrEmailForUpdate(String keyword) {
        List<User> candidates = entityManager.createQuery("SELECT u FROM User u WHERE "
                        + "(LOWER(u.username) = LOWER(:value) OR LOWER(u.email) = LOWER(:value)) ORDER BY u.id", User.class)
                .setParameter("value", keyword)
                .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                .getResultList();
        if (candidates.size() != 1) {
            return Optional.empty();
        }
        User user = candidates.getFirst();
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(user);
    }

    private Optional<User> readCurrentUnderLock(String predicate, Object value) {
        User user;
        try {
            user = entityManager.createQuery("SELECT u FROM User u WHERE " + predicate, User.class)
                    .setParameter("value", value)
                    .setLockMode(LockModeType.PESSIMISTIC_WRITE)
                    .getSingleResult();
        } catch (NoResultException noUser) {
            return Optional.empty();
        }
        // A request-scoped Hibernate context can already contain this row from a plain read.
        // Lock acquisition alone does not replace those managed field values.
        entityManager.refresh(user, LockModeType.PESSIMISTIC_WRITE);
        return Optional.of(user);
    }
}
