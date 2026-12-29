package com.ess.modules.room.service;

import com.ess.common.exception.BusinessException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** Protects natural-key references and saved schedule scopes without rewriting historical data. */
@Component
@RequiredArgsConstructor
public class CatalogIdentityGuard {
    private final JdbcTemplate jdbc;

    private static final String SUBJECT_REFERENCES = """
            SELECT EXISTS (SELECT 1 FROM student_enrollments
                           WHERE UPPER(TRIM(subject_code)) IN (?, ?))
                OR EXISTS (SELECT 1 FROM course_sections WHERE subject_id = ?)
                OR EXISTS (SELECT 1 FROM exam_sessions WHERE subject_id = ?)
            """;
    private static final String SAVED_SUBJECT_SCOPES = """
            SELECT requested_subject_codes FROM exam_schedules
            WHERE requested_subject_codes IS NOT NULL AND TRIM(requested_subject_codes) <> ''
            """;
    private static final String SUBJECT_IN_USE = "Không thể đổi mã hoặc xóa môn học: môn học hoặc mã môn đã được tham chiếu trong dữ liệu đăng ký, lớp học phần hoặc lịch thi.";

    /** Caller has already acquired the scheduling mutation gate in its writable transaction. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSubjectCodeChangeAllowed(Long subjectId, String oldCode, String newCode) {
        if (!Objects.equals(oldCode, newCode)) {
            requireUnreferencedSubject(subjectId, oldCode, newCode);
        }
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void requireSubjectDeleteAllowed(Long subjectId, String code) {
        requireUnreferencedSubject(subjectId, code, code);
    }

    private void requireUnreferencedSubject(Long subjectId, String oldCode, String newCode) {
        String oldKey = normalize(oldCode);
        String newKey = normalize(newCode);
        Boolean hasReference = jdbc.queryForObject(SUBJECT_REFERENCES, Boolean.class, oldKey, newKey, subjectId, subjectId);
        if (!Boolean.FALSE.equals(hasReference)) {
            throw new BusinessException(409, SUBJECT_IN_USE);
        }
        List<String> scopes = jdbc.queryForList(SAVED_SUBJECT_SCOPES, String.class);
        for (String scope : scopes) {
            if (scope == null || scope.isBlank()) continue;
            // A comma-bearing identifier cannot be safely distinguished in the comma-delimited scope.
            if (oldKey.contains(",") || newKey.contains(",")) throw new BusinessException(409, SUBJECT_IN_USE);
            for (String token : scope.split(",", -1)) {
                String key = normalize(token);
                if (!key.isEmpty() && (key.equals(oldKey) || key.equals(newKey))) {
                    throw new BusinessException(409, SUBJECT_IN_USE);
                }
            }
        }
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.ROOT);
    }
}
