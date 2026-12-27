package com.ess.modules.auth.repository;

import com.ess.modules.auth.entity.User;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import jakarta.persistence.NoResultException;
import jakarta.persistence.TypedQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class UserLockingRepositoryImplTest {

    @Mock private EntityManager manager;
    @Mock private TypedQuery<User> query;

    private UserLockingRepositoryImpl repository;

    @BeforeEach
    void setUp() {
        repository = new UserLockingRepositoryImpl();
        ReflectionTestUtils.setField(repository, "entityManager", manager);
    }

    @Test
    void idMutationRehydratesTheManagedAccountUnderTheWriteLock() {
        var current = User.builder().id(42L).username("qa-test").build();
        expectLockedQuery("u.id = :value", 42L);
        when(query.getSingleResult()).thenReturn(current);
        assertSame(current, repository.findByIdForUpdate(42L).orElseThrow());
        var order = inOrder(query, manager);
        order.verify(query).setLockMode(LockModeType.PESSIMISTIC_WRITE);
        order.verify(query).getSingleResult();
        order.verify(manager).refresh(current, LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void usernameAndAliasUseTheSameCurrentStateContract() {
        var current = User.builder().id(42L).username("qa-test").build();
        expectLockedQuery("u.username = :value", "qa-test");
        expectLockedQuery("(LOWER(u.username) = LOWER(:value) OR LOWER(u.email) = LOWER(:value)) ORDER BY u.id",
                "qa-test@example.test");
        when(query.getSingleResult()).thenReturn(current);
        when(query.getResultList()).thenReturn(List.of(current));
        assertSame(current, repository.findByUsernameForUpdate("qa-test").orElseThrow());
        assertSame(current, repository.findByUsernameOrEmailForUpdate("qa-test@example.test").orElseThrow());
        verify(manager, times(2)).refresh(current, LockModeType.PESSIMISTIC_WRITE);
    }

    @Test
    void nonexistentAccountIsEmptyWithoutAnEntityRefresh() {
        expectLockedQuery("u.id = :value", 42L);
        when(query.getSingleResult()).thenThrow(NoResultException.class);
        assertTrue(repository.findByIdForUpdate(42L).isEmpty());
        verify(manager, never()).refresh(any(), any(LockModeType.class));
    }

    @Test
    void ambiguousAliasReturnsEmptyAndNeverRefreshesEitherAccount() {
        var first = User.builder().id(41L).username("qa-collision@example.test").build();
        var second = User.builder().id(42L).username("qa-other").email("qa-collision@example.test").build();
        expectLockedQuery("(LOWER(u.username) = LOWER(:value) OR LOWER(u.email) = LOWER(:value)) ORDER BY u.id",
                "qa-collision@example.test");
        when(query.getResultList()).thenReturn(List.of(first, second));

        assertTrue(repository.findByUsernameOrEmailForUpdate("qa-collision@example.test").isEmpty());
        verify(manager, never()).refresh(any(), any(LockModeType.class));
    }

    private void expectLockedQuery(String predicate, Object value) {
        when(manager.createQuery("SELECT u FROM User u WHERE " + predicate, User.class)).thenReturn(query);
        when(query.setParameter("value", value)).thenReturn(query);
        when(query.setLockMode(LockModeType.PESSIMISTIC_WRITE)).thenReturn(query);
    }
}
