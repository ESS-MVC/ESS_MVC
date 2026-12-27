package com.ess.modules.auth.repository;

import com.ess.modules.auth.entity.User;

import java.util.Optional;

/** Current, write-locked account state; callers must hold a transaction and call before mutation. */
public interface UserLockingRepository {

    Optional<User> findByIdForUpdate(Long id);

    Optional<User> findByUsernameForUpdate(String username);

    Optional<User> findByUsernameOrEmailForUpdate(String keyword);
}
