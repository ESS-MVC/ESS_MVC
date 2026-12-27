package com.ess.modules.lecturer.service;

import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class DutyQueryServiceBranchTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private LecturerBusyTimeRepository busyTimeRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private StudentRegistrationRepository studentRegistrationRepository;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private FacultyNameResolver facultyNameResolver;

    private DutyQueryService service;

    @BeforeEach
    void setUp() {
        service = new DutyQueryService(
                invigilatorRepository, examSessionRepository, busyTimeRepository,
                withdrawRequestRepository, studentRegistrationRepository,
                examTimeframeConfigRepository, new DutyFilterMatcher(),
                new DutyAssembler(facultyNameResolver));
    }

    @Test
    @DisplayName("ESS-56: summary cộng cả đơn PENDING và PENDING_PEER; giáo viên không tồn tại trả mặc định")
    void getSummary_IncludesPendingPeer_AndUnknownTeacher() {
        TeacherPortalSummaryDTO unknown = service.getSummary("GV404");
        assertEquals("GV404", unknown.getTeacherCode());
        assertEquals(0, unknown.getAssignedDutiesCount());

        Invigilator gv = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. A").maxDutySlots(8).build();
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of());
        when(busyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(1L)).thenReturn(List.of());
        when(withdrawRequestRepository.countByTeacherIdAndStatus(1L, "PENDING")).thenReturn(2L);
        when(withdrawRequestRepository.countByTeacherIdAndStatus(1L, "PENDING_PEER")).thenReturn(3L);

        assertEquals(5, service.getSummary("GV001").getPendingWithdrawalsCount());
    }

    @Test
    @DisplayName("ESS-56: loadDuties xử lý range null, danh sách ca rỗng, bản ghi thống kê null/không phải số")
    void loadDuties_RangeNullAndEmptyAndMalformedRows() {
        Invigilator gv = Invigilator.builder().id(1L).teacherCode("GV001").fullName("TS. A").build();
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of());
        when(studentRegistrationRepository.countByExamSessionIdIn(anyList())).thenReturn(List.of());
        TeacherDutyFilter nullRange = new TeacherDutyFilter(
                null, null, null, null, null, null, null, null);
        assertTrue(service.loadDuties(gv, nullRange).isEmpty());

        ExamSchedule schedule = ExamSchedule.builder().id(7L).status("PUBLISHED").academicTerm("HK1").build();
        ExamSession s1 = ExamSession.builder().id(10L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(1)
                .examSchedule(schedule).build();
        ExamSession s2 = ExamSession.builder().id(11L).examDate(LocalDate.of(2026, 12, 25)).timeSlot(2)
                .examSchedule(schedule).build();
        when(examSessionRepository.findByInvigilatorId(1L)).thenReturn(List.of(s2, s1));
        when(studentRegistrationRepository.countByExamSessionIdIn(List.of(11L, 10L)))
                .thenReturn(Arrays.asList(
                        null,
                        new Object[]{10L},
                        new Object[]{null, 5L},
                        new Object[]{10L, 7L},
                        new Object[]{11L, "not-a-number"}));

        List<TeacherDutyDTO> duties = service.loadDuties(gv, null);
        assertEquals(2, duties.size());
        assertEquals(10L, duties.get(0).getSessionId());
        assertEquals(7, duties.get(0).getStudentCount());
        assertEquals(0, duties.get(1).getStudentCount());
    }
}
