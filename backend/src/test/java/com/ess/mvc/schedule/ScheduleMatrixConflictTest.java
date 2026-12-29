package com.ess.mvc.schedule;

import com.ess.modules.schedule.dto.*;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.schedule.service.ExamScheduleService;
import com.ess.modules.schedule.service.ScheduleEditPolicy;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.ui.ExtendedModelMap;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ScheduleMatrixConflictTest {
    @Test
    void scopedDragReturnsMeaningfulConflictAndStringIdsWithoutRounding() throws Exception {
        var service = mock(ExamScheduleService.class);
        var repository = mock(ExamSessionRepository.class);
        long source = 9007199254740993L;
        long peer = 9007199254740997L;
        when(repository.findScheduleIdBySessionId(source)).thenReturn(Optional.of(6L));
        when(service.moveSession(any())).thenReturn(DragDropResultDTO.builder().moved(false)
                .message("Rejected").conflicts(List.of(Conflict.builder()
                        .conflictType("HC07_DEPARTMENT_MISMATCH").description("Original server detail")
                        .sessionId1(source).sessionId2(peer).isHardConstraint(true).build())).build());
        var controller = new ScheduleMatrixController(service, new ScheduleEditPolicy(),
                new ScheduleMatrixReadService(repository, mock(SubjectRepository.class)));
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post("/mvc/schedules/6/move-data").param("sessionId", Long.toString(source))
                        .param("targetRoomId", "2").param("targetDate","2027-01-06").param("targetTimeSlot","2"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.moved").value(false))
                .andExpect(jsonPath("$.conflicts[0].conflictType").value("HC07_DEPARTMENT_MISMATCH"))
                .andExpect(jsonPath("$.conflicts[0].title").value("[HC-07] Không đúng quy tắc bộ môn"))
                .andExpect(jsonPath("$.conflicts[0].description").value("Original server detail"))
                .andExpect(jsonPath("$.conflicts[0].sessionId1").value(Long.toString(source)))
                .andExpect(jsonPath("$.conflicts[0].sessionId2").value(Long.toString(peer)));
        verify(service, times(1)).moveSession(any());
    }

    @Test
    void scopedMoveRejectsForeignSessionBeforeMutation() throws Exception {
        var service = mock(ExamScheduleService.class);
        var repository = mock(ExamSessionRepository.class);
        when(repository.findScheduleIdBySessionId(4L)).thenReturn(Optional.of(7L));
        var controller = new ScheduleMatrixController(service, new ScheduleEditPolicy(),
                new ScheduleMatrixReadService(repository, mock(SubjectRepository.class)));
        MockMvcBuilders.standaloneSetup(controller).build()
                .perform(post("/mvc/schedules/6/move-data").param("sessionId","4").param("targetRoomId","2")
                        .param("targetDate","2027-01-06").param("targetTimeSlot","2"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.moved").value(false));
        verifyNoInteractions(service);
    }

    @Test
    void exactSessionFocusOverridesFiltersAndUsesActualDaySlotRoom() {
        var service = mock(ExamScheduleService.class);
        var actualDay = LocalDate.of(2027,1,7);
        var session = MatrixSessionDTO.builder().sessionId(9L).examDate(actualDay).timeSlot(3)
                .roomId(22L).subjectId(99L).subjectCode("M1").subjectName("Java").invigilators(List.of()).build();
        when(service.getScheduleMatrix(6L)).thenReturn(ScheduleMatrixDTO.builder().scheduleId(6L)
                .status("DRAFT").rooms(List.of(MatrixRoomDTO.builder().roomId(22L).building("B").build()))
                .slots(List.of(MatrixSlotDTO.builder().examDate(actualDay).timeSlot(3).build()))
                .sessions(List.of(session)).build());
        var model = new ExtendedModelMap();
        new ScheduleMatrixController(service, new ScheduleEditPolicy(), mock(ScheduleMatrixReadService.class))
                .matrix(6L, actualDay.minusDays(2), "A", "wrong", 1, 9L, null, null, model);
        assertEquals(actualDay, model.get("selectedDate"));
        assertEquals(3, model.get("slot"));
        assertEquals(22L, model.get("focusRoom"));
        assertNull(model.get("subject"));
        assertNull(model.get("building"));
        @SuppressWarnings("unchecked")
        var rows = (List<ScheduleMatrixController.Row>) model.get("rows");
        assertEquals(9L, rows.getFirst().cells().getFirst().sessions().getFirst().getSessionId());
    }

    @Test
    void displaysActualStaffingRulesAndDoesNotClassifyLegacyTheoryAsEssay() {
        var one = MatrixInvigilatorDTO.builder().id(1L).build();
        var two = MatrixInvigilatorDTO.builder().id(2L).build();
        var session = MatrixSessionDTO.builder().invigilators(List.of(one)).build();
        var mcq = ScheduleMatrixController.staffingView(session, Subject.builder().examFormat("MULTIPLE_CHOICE").build(), 1);
        assertEquals(1, mcq.required());
        assertFalse(mcq.countMismatch());
        var essay = ScheduleMatrixController.staffingView(session, Subject.builder().examFormat("ESSAY").build(), 1);
        assertEquals(2, essay.required());
        assertTrue(essay.countMismatch());
        assertTrue(essay.rule().contains("khác bộ môn"));
        session.setInvigilators(List.of(one,two));
        var oral = ScheduleMatrixController.staffingView(session, Subject.builder().examFormat("ORAL").build(), 1);
        assertFalse(oral.countMismatch());
        assertTrue(oral.rule().contains("bộ môn phụ trách"));
        var legacy = ScheduleMatrixController.staffingView(session, Subject.builder().examFormat("THEORY").build(), 1);
        assertNull(legacy.required());
        session.setInvigilators(List.of(one,one));
        assertTrue(ScheduleMatrixController.staffingView(session, Subject.builder().examFormat("ESSAY").build(), 1).countMismatch());
    }

    @Test
    void staffingWarningReportsMissingCompatibleProctorsInTheActualCell() {
        var first = MatrixInvigilatorDTO.builder().id(1L).departmentId(7L).build();
        var sameDepartment = MatrixInvigilatorDTO.builder().id(2L).departmentId(7L).build();
        var otherDepartment = MatrixInvigilatorDTO.builder().id(3L).departmentId(8L).build();
        var session = MatrixSessionDTO.builder().invigilators(List.of(first, sameDepartment)).build();
        var essaySubject = Subject.builder().examFormat("ESSAY").build();
        var essay = ScheduleMatrixController.staffingView(session, essaySubject, 1);
        assertFalse(essay.countMismatch(), "Two people present but not a valid essay pair");
        assertTrue(essay.hasWarning());
        assertEquals(1, essay.missing());
        assertTrue(essay.departmentWarning().contains("HC-07"));
        session.setInvigilators(List.of(first, otherDepartment));
        assertFalse(ScheduleMatrixController.staffingView(session, essaySubject, 1).hasWarning());
        var oralSubject = Subject.builder().examFormat("ORAL").responsibleDepartmentId(7L).build();
        assertEquals(1, ScheduleMatrixController.staffingView(session, oralSubject, 1).missing());
        session.setInvigilators(List.of(first, sameDepartment));
        assertFalse(ScheduleMatrixController.staffingView(session, oralSubject, 1).hasWarning());
        oralSubject.setResponsibleDepartmentId(null);
        var unresolved = ScheduleMatrixController.staffingView(session, oralSubject, 1);
        assertNull(unresolved.departmentEligible());
        assertTrue(unresolved.hasWarning());
        assertEquals(0, unresolved.missing(), "Do not invent a number if the responsible department is unknown");
    }

    @Test
    void hcLabelsDoNotConflateStaffingSpecialRoomAndDepartmentRules() {
        assertTrue(ScheduleMatrixController.conflictTitle("HC04_INVIGILATOR_COUNT").contains("số lượng"));
        assertTrue(ScheduleMatrixController.conflictTitle("HC07_DEPARTMENT_UNRESOLVED").contains("Thiếu dữ liệu"));
        assertTrue(ScheduleMatrixController.conflictTitle("SPECIAL_ROOM_MISMATCH").contains("Phòng"));
        assertTrue(ScheduleMatrixController.conflictTitle("ROOM_INACTIVE").contains("không hoạt động"));
    }

    @Test
    void staffingUsesSavedVersionAndNeverGuessesUnknownVersion() {
        var first = MatrixInvigilatorDTO.builder().id(1L).departmentId(7L).build();
        var second = MatrixInvigilatorDTO.builder().id(2L).departmentId(7L).build();
        var session = MatrixSessionDTO.builder().invigilators(List.of(first, second)).build();
        var mcqSubject = Subject.builder().examFormat("MULTIPLE_CHOICE").build();
        assertEquals(1, ScheduleMatrixController.staffingView(session, mcqSubject, 1).required());
        assertEquals(1, ScheduleMatrixController.staffingView(session, mcqSubject, 2).required());
        assertTrue(ScheduleMatrixController.staffingView(session, mcqSubject, 2).countMismatch());
        var mcq2 = ScheduleMatrixController.staffingView(session, mcqSubject, 3);
        assertEquals(2, mcq2.required());
        assertEquals("2 giám thị", mcq2.rule());
        assertFalse(mcq2.hasWarning(), "Same-department MCQ2 pair valid for staffing and HC07");
        session.setInvigilators(List.of(first, first));
        assertTrue(ScheduleMatrixController.staffingView(session, mcqSubject, 3).countMismatch());
        var unknown = ScheduleMatrixController.staffingView(session, mcqSubject, 4);
        assertNull(unknown.required());
        assertTrue(unknown.hasWarning());
        assertTrue(unknown.rule().contains("chưa được hỗ trợ"));
        assertNull(ScheduleMatrixController.staffingView(session, mcqSubject, null).required());
    }

    @Test
    void savedMatrixScopeControlsStaffingAndUnknownCannotBeEdited() {
        var service = mock(ExamScheduleService.class);
        var lookup = mock(ScheduleMatrixReadService.class);
        var snapshots = mock(ScheduleSnapshotPresentation.class);
        var controller = new ScheduleMatrixController(service, new ScheduleEditPolicy(), lookup);
        org.springframework.test.util.ReflectionTestUtils.setField(controller, "snapshotPresentation", snapshots);
        var today = LocalDate.of(2027, 1, 6);
        var row = MatrixSessionDTO.builder().sessionId(2L).examDate(today).timeSlot(1)
                .roomId(3L).subjectId(4L).invigilators(List.of(MatrixInvigilatorDTO.builder().id(5L).build())).build();
        when(lookup.subjectsById(List.of(4L))).thenReturn(java.util.Map.of(4L,
                Subject.builder().id(4L).examFormat("MULTIPLE_CHOICE").build()));
        when(service.getScheduleMatrix(1L)).thenReturn(ScheduleMatrixDTO.builder().scheduleId(1L).status("DRAFT")
                .rooms(List.of(MatrixRoomDTO.builder().roomId(3L).building("B").build()))
                .slots(List.of(MatrixSlotDTO.builder().examDate(today).timeSlot(1).build()))
                .sessions(List.of(row)).build());
        when(snapshots.scheduleScopes(List.of(1L))).thenReturn(java.util.Map.of(1L,
                new ScheduleSnapshotPresentation.ScheduleScope(1L,3,null,null,0,0)));
        var model = new ExtendedModelMap();
        controller.matrix(1L,today,null,null,null,null,null,null,model);
        var staff = (ScheduleMatrixController.StaffingView) ((java.util.Map<?,?>) model.get("staffingBySession")).get(2L);
        assertEquals(2,staff.required());
        assertEquals(1L,staff.missing());
        when(snapshots.scheduleScopes(List.of(1L))).thenReturn(java.util.Map.of(1L,
                new ScheduleSnapshotPresentation.ScheduleScope(1L,4,null,null,0,0)));
        var unsupported = new ExtendedModelMap();
        controller.matrix(1L,today,null,null,null,null,null,null,unsupported);
        assertEquals(false,unsupported.get("editable"));
        assertNull(((ScheduleMatrixController.StaffingView)((java.util.Map<?,?>)unsupported.get("staffingBySession")).get(2L)).required());
    }

}
