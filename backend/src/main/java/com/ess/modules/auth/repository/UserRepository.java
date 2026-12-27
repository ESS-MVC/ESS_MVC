package com.ess.modules.auth.repository;

import com.ess.modules.auth.entity.User;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface UserRepository extends JpaRepository<User, Long>, UserLockingRepository {

    Optional<User> findByUsername(String username);

    java.util.List<User> findByUsernameIn(java.util.Collection<String> usernames);

    boolean existsByUsername(String username);

    boolean existsByEmail(String email);

    @Query("SELECT u FROM User u WHERE LOWER(u.username) = LOWER(:keyword) OR LOWER(u.email) = LOWER(:keyword)")
    List<User> findLoginCandidates(@Param("keyword") String keyword);

    /** Distinct accounts sharing an identifier are ambiguous; never choose one arbitrarily. */
    default Optional<User> findByUsernameOrEmail(String keyword) {
        List<User> candidates = findLoginCandidates(keyword);
        return candidates.size() == 1 ? Optional.of(candidates.getFirst()) : Optional.empty();
    }

    Page<User> findByRole_RoleName(String roleName, Pageable pageable);

    Page<User> findByFullNameContainingIgnoreCaseOrUsernameContainingIgnoreCase(String fullName, String username, Pageable pageable);

    @Query("""
            SELECT u FROM User u
            WHERE (:roleName IS NULL OR u.role.roleName = :roleName)
              AND (:keyword IS NULL
                   OR LOWER(u.fullName) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(u.username) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(u.email) LIKE LOWER(CONCAT('%', :keyword, '%')))
            """)
    Page<User> searchUsers(@Param("roleName") String roleName, @Param("keyword") String keyword, Pageable pageable);

    // Reuse the portal principal/code relation, never names, email or a subject's faculty.
    // Student faculty is imported text: match the catalog label case-insensitively, without
    // MySQL's accent-insensitive collation treating an unrecognized spelling as canonical.
    @Query("""
            SELECT u FROM User u
            WHERE (:roleName IS NULL OR u.role.roleName = :roleName)
              AND (:keyword IS NULL
                   OR LOWER(u.fullName) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(u.username) LIKE LOWER(CONCAT('%', :keyword, '%'))
                   OR LOWER(u.email) LIKE LOWER(CONCAT('%', :keyword, '%')))
              AND ((u.role.roleName = 'ROLE_TEACHER' AND EXISTS (
                        SELECT 1 FROM Invigilator i
                        WHERE i.teacherCode = u.username AND i.facultyId = :facultyId))
                   OR (u.role.roleName = 'ROLE_STUDENT' AND EXISTS (
                        SELECT 1 FROM Student s WHERE s.studentCode = u.username
                          AND FUNCTION('hex', LOWER(TRIM(s.faculty))) = FUNCTION('hex', LOWER(:facultyName)))))
            """)
    Page<User> searchUsersInFaculty(@Param("roleName") String roleName, @Param("keyword") String keyword,
                                    @Param("facultyId") Long facultyId, @Param("facultyName") String facultyName,
                                    Pageable pageable);

    long countByRole_RoleName(String roleName);

    long countByIsLockedTrue();
}
