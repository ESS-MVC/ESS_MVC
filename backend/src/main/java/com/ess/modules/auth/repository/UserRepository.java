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

    @Query("SELECT u FROM User u WHERE LOWER(u.username) IN :keys OR LOWER(u.email) IN :keys")
    List<User> findLoginCandidatesIn(@Param("keys") java.util.Collection<String> keys);

    /** Check the login namespace for new, not pre-existing, accounts under ROLE_ADMIN lock. */
    static void checkNewIdentifiers(UserRepository repo, List<String> identifiers) {
        java.util.Set<String> normalized = new java.util.HashSet<>();
        for (String identifier : identifiers) {
            if (identifier == null || identifier.isBlank())
                throw new com.ess.common.exception.BusinessException(409,"Thiếu định danh tài khoản.");
            String key = java.text.Normalizer.normalize(identifier.trim().toLowerCase(java.util.Locale.ROOT),
                    java.text.Normalizer.Form.NFKD).replaceAll("\\p{M}+", "");
            if (!normalized.add(key))
                throw new com.ess.common.exception.BusinessException(409,"Trùng định danh tài khoản trong lô.");
        }
        var lower=identifiers.stream().map(s -> s.trim().toLowerCase(java.util.Locale.ROOT)).toList();
        for(int start=0;start<lower.size();start+=1000) {
            if(!repo.findLoginCandidatesIn(lower.subList(start,Math.min(lower.size(),start+1000))).isEmpty())
                throw new com.ess.common.exception.BusinessException(409,"Tên đăng nhập hoặc email đã được sử dụng.");
        }
    }

    // Use the database's own equality/collation, not an approximation in Java. Scope
    // to identifiers of just-created users so unrelated legacy aliases remain untouched.
    @Query("SELECT COUNT(u) FROM User u, User v WHERE u.id <> v.id AND LOWER(u.username) = LOWER(v.email) AND LOWER(u.username) IN :keys")
    long countCrossColumnLoginConflicts(@Param("keys") java.util.Collection<String> keys);

    static void checkPersistedCrossColumnIdentifiers(UserRepository repo, List<String> identifiers) {
        var lower=identifiers.stream().map(s -> s.trim().toLowerCase(java.util.Locale.ROOT)).toList();
        for(int start=0;start<lower.size();start+=1000) {
            if(repo.countCrossColumnLoginConflicts(lower.subList(start,Math.min(lower.size(),start+1000)))>0)
                throw new com.ess.common.exception.BusinessException(409,"Tên đăng nhập và email xung đột theo đối chiếu cơ sở dữ liệu.");
        }
    }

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

    /** Shared SQL predicate: database collation determines aliases; never assume Java normalization is identical. */
    String PRODUCTION_SEED_PREDICATE = "(SHA2(password_hash, 256) IN (:fingerprints) "
            + "OR LOWER(TRIM(username)) IN (:identifiers) OR LOWER(TRIM(email)) IN (:identifiers))";

    /** Select only IDs before acquiring ordered row locks and re-reading managed state. */
    @Query(value = "SELECT id FROM users WHERE " + PRODUCTION_SEED_PREDICATE + " ORDER BY id", nativeQuery = true)
    List<Long> findProductionSeedCandidateIds(@Param("fingerprints") java.util.Collection<String> fingerprints,
                                               @Param("identifiers") java.util.Collection<String> identifiers);

    /** Positive eligibility by primary key: no row, null fields or reserved identity all fail closed. */
    @Query(value = "SELECT COUNT(*) FROM users WHERE id=:id AND NOT " + PRODUCTION_SEED_PREDICATE, nativeQuery = true)
    long countProductionEligibleAccountById(@Param("id") Long id,
                                            @Param("fingerprints") java.util.Collection<String> fingerprints,
                                            @Param("identifiers") java.util.Collection<String> identifiers);

    long countByRole_RoleName(String roleName);

    long countByIsLockedTrue();
}
