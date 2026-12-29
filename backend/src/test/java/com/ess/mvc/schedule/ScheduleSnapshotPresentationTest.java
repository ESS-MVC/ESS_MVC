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

    @Test void supportedV3UsesItsOwnScopeAndStaffingLabels() {
        var school = new ScheduleSnapshotPresentation.ScheduleScope(3L,3,null,null,2,1);
        assertTrue(school.campus());
        assertFalse(school.legacy());
        assertEquals("V3 · Toàn trường", school.label());
        assertTrue(school.staffingLabel().startsWith("2 giám thị"));
        var faculty = new ScheduleSnapshotPresentation.ScheduleScope(3L,3,10L,"CNTT",2,1);
        assertTrue(faculty.label().startsWith("V3 · CNTT"));
        assertTrue(new ScheduleSnapshotPresentation.ScheduleScope(1L,1,null,null,0,0).staffingLabel().startsWith("1 giám thị"));
        assertTrue(new ScheduleSnapshotPresentation.ScheduleScope(2L,2,null,null,0,0).staffingLabel().startsWith("1 giám thị"));
    }

    @Test void unknownPolicyDoesNotPretendToBeV1OrCampusV2() {
        for (int version : new int[]{0, 4, Integer.MAX_VALUE}) {
            var scope = new ScheduleSnapshotPresentation.ScheduleScope(7L,version,null,null,0,0);
            assertFalse(scope.supported());
            assertFalse(scope.campus());
            assertFalse(scope.legacy());
            assertTrue(scope.label().startsWith("V" + version));
            assertTrue(scope.staffingLabel().contains("chưa được hỗ trợ"));
            assertFalse(scope.label().contains("Toàn trường"));
        }
    }

}
