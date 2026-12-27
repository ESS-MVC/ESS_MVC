package com.ess.mvc.schedule;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ScheduleSnapshotPresentationTest {
    @Test void legacyNullScopeIsNotPresentedAsWholeSchool() {
        var legacy = new ScheduleSnapshotPresentation.ScheduleScope(1L,1,null,null,0,0);
        assertTrue(legacy.legacy());
        assertTrue(legacy.label().contains("Chưa lưu phạm vi khoa"));
        assertFalse(legacy.label().contains("Toàn trường"));
    }

    @Test void onlyV2NullFacultyMeansWholeSchool() {
        var school = new ScheduleSnapshotPresentation.ScheduleScope(1L,2,null,null,2,1);
        assertFalse(school.legacy());
        assertEquals("V2 · Toàn trường", school.label());
        assertEquals(2L, school.sectionCount());
        assertEquals(1L, school.directTeacherCount());
    }

    @Test void missingCatalogTextKeepsExactIdAndDoesNotInferTeacher() {
        var info = new ScheduleSnapshotPresentation.SessionScope(1L,12L,"Mã đã biết",34L,null,null,
                "Không dùng mã nếu ID null","Tên không làm nguồn suy diễn",null,null);
        assertTrue(info.sectionLabel().startsWith("#34"));
        assertEquals("Không lưu snapshot",info.directTeacherLabel());
        assertTrue(info.facultyLabel().endsWith("[#12]"));
    }
}
