package com.ess.modules.section;

import java.util.Set;

/** Immutable solver input; no department/teacher inference or fallback. */
public record SectionSnapshot(Long id, String termCode, Long subjectId, String courseClassCode,
        Long organizingFacultyId, long teachingRevision, boolean active,
        Set<Long> teacherIds, Set<String> studentCodes) {
    public SectionSnapshot {
        teacherIds = Set.copyOf(teacherIds);
        studentCodes = Set.copyOf(studentCodes);
    }
}
