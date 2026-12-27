package com.ess.mvc;

import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class MvcNavigationTest {
    private List<String> paths(String role) {
        var auth = new UsernamePasswordAuthenticationToken("demo", "", List.of(new SimpleGrantedAuthority("ROLE_" + role)));
        return new MvcNavigation().navigation(auth).stream().flatMap(g -> g.links().stream()).map(MvcNavigation.Link::path).toList();
    }
    @Test void adminGetsBackupButNotOfficerOnlyProposalReview() {
        assertTrue(paths("ADMIN").contains("/mvc/admin/backups"));
        assertFalse(paths("ADMIN").contains("/mvc/co-invigilation/review"));
    }
    @Test void officerGetsScheduleButNotBackups() {
        assertTrue(paths("EXAM_OFFICER").contains("/mvc/schedules"));
        assertTrue(paths("EXAM_OFFICER").contains("/mvc/co-invigilation/review"));
        assertFalse(paths("EXAM_OFFICER").contains("/mvc/admin/backups"));
    }
    @Test void teacherAndStudentDontSeeStaffRoutes() {
        assertTrue(paths("TEACHER").contains("/mvc/teacher"));
        assertTrue(paths("STUDENT").contains("/mvc/student"));
        for (String role : List.of("TEACHER", "STUDENT")) {
            assertFalse(paths(role).contains("/mvc/users"));
            assertFalse(paths(role).contains("/mvc/schedules"));
            assertFalse(paths(role).contains("/mvc/admin/backups"));
        }
        assertTrue(new MvcNavigation().navigation(null).isEmpty());
    }
}
