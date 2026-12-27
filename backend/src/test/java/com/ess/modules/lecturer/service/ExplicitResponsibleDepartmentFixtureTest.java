package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Invigilator;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExplicitResponsibleDepartmentFixtureTest {
    // Synthetic data for this test only. Nothing registers a production catalog source.
    private static final Map<String, Long> CATALOG = Map.of("SYNTHETIC-SUBJECT-B", 20L);

    @Test
    void aPairAssignedToTheFixtureCatalogDepartmentPasses() {
        assertTrue(SubjectPolicy.matchesResponsibleDepartmentPair(
                CATALOG.get("SYNTHETIC-SUBJECT-B"), teacher(1L, 20L), teacher(2L, 20L)));
    }

    @Test
    void sameButWrongDepartmentIsNotEquivalentToTheResponsibleDepartment() {
        assertFalse(SubjectPolicy.matchesResponsibleDepartmentPair(
                CATALOG.get("SYNTHETIC-SUBJECT-B"), teacher(1L, 10L), teacher(2L, 10L)));
    }

    @Test
    void oneCorrectAndOneWrongDepartmentFails() {
        assertFalse(SubjectPolicy.matchesResponsibleDepartmentPair(
                CATALOG.get("SYNTHETIC-SUBJECT-B"), teacher(1L, 20L), teacher(2L, 10L)));
    }

    @Test
    void missingDepartmentOnEitherSideCannotEstablishCompliance() {
        assertFalse(SubjectPolicy.matchesResponsibleDepartmentPair(
                CATALOG.get("NO-OFFICIAL-MAPPING"), teacher(1L, 20L), teacher(2L, 20L)));
        assertFalse(SubjectPolicy.matchesResponsibleDepartmentPair(
                CATALOG.get("SYNTHETIC-SUBJECT-B"), teacher(1L, 20L), teacher(2L, null)));
    }

    private static Invigilator teacher(Long id, Long departmentId) {
        return Invigilator.builder().id(id).departmentId(departmentId).build();
    }
}

