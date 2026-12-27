package com.ess.modules.auth.repository;

import com.ess.modules.auth.entity.User;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class UserRepositoryLoginCandidatesTest {
    @Test
    void resolvesUniqueAccountAndFailsClosedForCrossFieldAmbiguity() {
        var repository = mock(UserRepository.class, CALLS_REAL_METHODS);
        var first = User.builder().id(1L).username("qa-shared@example.test").email("qa-unique@example.test").build();
        var second = User.builder().id(2L).username("qa-second").email("qa-shared@example.test").build();
        doReturn(List.of(first, second)).when(repository).findLoginCandidates("qa-shared@example.test");
        doReturn(List.of(first)).when(repository).findLoginCandidates("qa-unique@example.test");
        doReturn(List.of()).when(repository).findLoginCandidates("qa-missing");
        assertTrue(repository.findByUsernameOrEmail("qa-shared@example.test").isEmpty());
        assertSame(first, repository.findByUsernameOrEmail("qa-unique@example.test").orElseThrow());
        assertTrue(repository.findByUsernameOrEmail("qa-missing").isEmpty());
    }
}
