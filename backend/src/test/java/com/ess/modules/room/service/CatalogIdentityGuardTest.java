package com.ess.modules.room.service;

import com.ess.common.exception.BusinessException;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class CatalogIdentityGuardTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final CatalogIdentityGuard guard = new CatalogIdentityGuard(jdbc);

    @Test
    void unchangedIdentifierRequiresNoReferenceQuery() {
        assertDoesNotThrow(() -> guard.requireSubjectCodeChangeAllowed(7L,"OLD","OLD"));
        verifyNoInteractions(jdbc);
    }

    @Test
    void referencesBlockOldOrNewCodeAndNumericSubjectLinks() {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("OLD"),eq("NEW"),eq(7L),eq(7L)))
                .thenReturn(true);
        assertEquals(409,assertThrows(BusinessException.class,
                () -> guard.requireSubjectCodeChangeAllowed(7L," old ","new")).getCode());
        verify(jdbc).queryForObject(argThat(sql -> sql.contains("student_enrollments")
                        && sql.contains("UPPER(TRIM(subject_code)) IN (?, ?)")
                        && sql.contains("course_sections WHERE subject_id = ?")
                        && sql.contains("exam_sessions WHERE subject_id = ?")),
                eq(Boolean.class),eq("OLD"),eq("NEW"),eq(7L),eq(7L));
        verify(jdbc,never()).queryForList(anyString(),eq(String.class));
    }

    @Test
    void requestedScopeRejectsExactOldAndTargetOrphanTokensButNotSubstrings() {
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq("OLD"),eq("NEW"),eq(7L),eq(7L))).thenReturn(false);
        when(jdbc.queryForList(anyString(),eq(String.class))).thenReturn(List.of("NEW2,XOLD"),
                List.of("X, old ,Z"),List.of("NEW, OTHER"));
        assertDoesNotThrow(() -> guard.requireSubjectCodeChangeAllowed(7L,"OLD","NEW"));
        assertEquals(409,assertThrows(BusinessException.class,
                () -> guard.requireSubjectCodeChangeAllowed(7L,"OLD","NEW")).getCode());
        assertEquals(409,assertThrows(BusinessException.class,
                () -> guard.requireSubjectCodeChangeAllowed(7L,"OLD","NEW")).getCode());
    }

    @Test
    void deletionChecksSameKeyAndSavedScopesWithoutRejectingUnreferencedSubject() {
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq("OLD"),eq("OLD"),eq(7L),eq(7L)))
                .thenReturn(true,false,false);
        when(jdbc.queryForList(anyString(),eq(String.class))).thenReturn(List.of("S,OLD"),List.of("S,OLD2"));
        assertEquals(409,assertThrows(BusinessException.class,() -> guard.requireSubjectDeleteAllowed(7L,"OLD")).getCode());
        assertEquals(409,assertThrows(BusinessException.class,() -> guard.requireSubjectDeleteAllowed(7L,"OLD")).getCode());
        assertDoesNotThrow(() -> guard.requireSubjectDeleteAllowed(7L,"OLD"));
    }

    @Test
    void ambiguousDelimitedIdentifierAndIndeterminateSqlResultFailClosed() {
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq("A,B"),eq("NEW"),eq(7L),eq(7L)))
                .thenReturn(false);
        when(jdbc.queryForList(anyString(),eq(String.class))).thenReturn(List.of("A,B"));
        assertEquals(409,assertThrows(BusinessException.class,
                () -> guard.requireSubjectCodeChangeAllowed(7L,"A,B","NEW")).getCode());
        when(jdbc.queryForObject(anyString(),eq(Boolean.class),eq("OLD"),eq("NEW"),eq(7L),eq(7L)))
                .thenReturn(null);
        assertEquals(409,assertThrows(BusinessException.class,
                () -> guard.requireSubjectCodeChangeAllowed(7L,"OLD","NEW")).getCode());
    }
}
