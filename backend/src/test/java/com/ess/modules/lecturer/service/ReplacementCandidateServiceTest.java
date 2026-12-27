package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReplacementCandidateServiceTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private FacultyRepository facultyRepository;

    @Test
    void overlappingDutyInSameDraftIsNotAvailableButDraftOfAnotherCandidateIsIndependent() {
        Invigilator candidate = Invigilator.builder().id(2L).maxDutySlots(8).isActive(true).build();
        LocalDate date = LocalDate.now().plusDays(10);
        ExamSchedule draft = ExamSchedule.builder().id(7L).status("DRAFT").build();
        ExamSchedule alternativeDraft = ExamSchedule.builder().id(8L).status("DRAFT").build();
        ExamSession target = ExamSession.builder().id(101L).examSchedule(draft).examDate(date)
                .timeSlot(2).invigilators(List.of()).build();
        ExamSession conflict = ExamSession.builder().id(102L).examSchedule(draft).examDate(date)
                .timeSlot(2).build();
        ExamSession other = ExamSession.builder().id(103L).examSchedule(alternativeDraft)
                .examDate(date).timeSlot(2).build();
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(conflict), List.of(other));

        ReplacementCandidateService service = new ReplacementCandidateService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, new FacultyNameResolver(facultyRepository));

        assertFalse(service.isAvailableForSession(candidate, target, null));
        assertTrue(service.isAvailableForSession(candidate, target, null));
    }

    @Test
    void doesNotPassSubjectPolicyWhenOriginalInvigilatorIsMissing() {
        Invigilator candidate = Invigilator.builder().id(2L).facultyId(1L).departmentId(10L)
                .maxDutySlots(8).isActive(true).build();
        Subject practical = Subject.builder().id(1L).subjectName("Thực hành mạng")
                .examFormat("COMPUTER_PRACTICE").faculty("CNTT").isGeneral(false).build();
        ExamSession session = ExamSession.builder()
                .id(100L)
                .examSchedule(ExamSchedule.builder().id(1L).build())
                .examDate(LocalDate.now().plusDays(10))
                .timeSlot(1)
                .subject(practical)
                .invigilators(List.of())
                .build();

        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(1L, 2L)).thenReturn(0L);
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(2L)).thenReturn(List.of());

        ReplacementCandidateService service = new ReplacementCandidateService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, new FacultyNameResolver(facultyRepository));

        assertFalse(service.isEligibleForSession(candidate, session, null));
    }
}
