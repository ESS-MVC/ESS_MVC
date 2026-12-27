package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.room.entity.Room;

import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class ScheduleReviewRecoveryTest {

    @Mock private ExamScheduleRepository examScheduleRepository;
    @Mock private ScheduleUnlockRequestRepository unlockRequestRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private StudentEnrollmentRepository studentEnrollmentRepository;
    @Mock private LifecycleSuccessAuditWriter auditWriter;
    @Mock private PublicationNotificationOutbox emailNotificationService;

    private ScheduleLifecycleService lifecycleService;

    @BeforeEach
    void setUp() {
        lifecycleService = new ScheduleLifecycleService(examScheduleRepository, unlockRequestRepository, auditWriter);
        lifecycleService.setExamSessionRepository(examSessionRepository);
        lifecycleService.setStudentEnrollmentRepository(studentEnrollmentRepository);
        lifecycleService.setEmailNotificationService(emailNotificationService);
    }

    @Test
    @DisplayName("Phase 3.2: Xóa ca bắt buộc (thiếu môn IT001) bị chặn ngay lúc gửi duyệt (409)")
    void submitForApprovalRejectsMissingMandatorySubject() {
        ExamSchedule draft = ExamSchedule.builder()
                .id(32L).academicTerm("HK1_2026").status("DRAFT").isLocked(false).build();
        Subject math = Subject.builder().subjectCode("MATH101").subjectName("Giải tích 1").build();
        ExamSession mathSession = ExamSession.builder()
                .id(101L).examSchedule(draft).subject(math).examDate(LocalDate.of(2026, 12, 21)).timeSlot(1)
                .room(Room.builder().id(1L).roomCode("R01").isActive(true).capacity(40).build())
                .registrations(List.of(StudentRegistration.builder().mssv("SV001").fullName("An").build()))
                .build();

        StudentEnrollment mathEnroll = StudentEnrollment.builder()
                .studentCode("SV001").subjectCode("MATH101").semesterId("HK1_2026").isEligible(true).build();
        StudentEnrollment itEnroll = StudentEnrollment.builder()
                .studentCode("SV001").subjectCode("IT001").semesterId("HK1_2026").isEligible(true).build();

        when(examScheduleRepository.findByIdForUpdate(32L)).thenReturn(Optional.of(draft));
        when(examSessionRepository.findByExamScheduleId(32L)).thenReturn(List.of(mathSession));
        when(studentEnrollmentRepository.findAll()).thenReturn(List.of(mathEnroll, itEnroll));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> lifecycleService.submitForApproval(32L, "khaothi"));
        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("IT001"));
        assertEquals("DRAFT", draft.getStatus());
    }

    @Test
    @DisplayName("Phase 3.2: Lịch APPROVED gặp lỗi 409 khi publish có thể trả về DRAFT với lý do và audit, không phát email công bố")
    void approvedScheduleFailingPublishCanReturnToDraftAndRecover() {
        ExamSchedule approved = ExamSchedule.builder()
                .id(32L)
                .academicTerm("HK1_2026")
                .status("APPROVED")
                .isLocked(false)
                .approvedBy("admin")
                .approvedAt(LocalDateTime.now())
                .build();
        Subject math = Subject.builder().subjectCode("MATH101").subjectName("Giải tích 1").build();
        ExamSession mathSession = ExamSession.builder()
                .id(101L).examSchedule(approved).subject(math).examDate(LocalDate.of(2026, 12, 21)).timeSlot(1)
                .room(Room.builder().id(1L).roomCode("R01").isActive(true).capacity(40).build())
                .registrations(List.of(StudentRegistration.builder().mssv("SV001").fullName("An").build()))
                .build();

        StudentEnrollment mathEnroll = StudentEnrollment.builder()
                .studentCode("SV001").subjectCode("MATH101").semesterId("HK1_2026").isEligible(true).build();
        StudentEnrollment newItEnroll = StudentEnrollment.builder()
                .studentCode("SV001").subjectCode("IT001").semesterId("HK1_2026").isEligible(true).build();

        var row = SchedulePublicationTermGuardTest.state(32L, "HK1_2026", "APPROVED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(row));
        when(examScheduleRepository.lockPublicationState(32L)).thenReturn(Optional.of(row));
        when(examScheduleRepository.findById(32L)).thenReturn(Optional.of(approved));
        when(examScheduleRepository.findByIdForUpdate(32L)).thenReturn(Optional.of(approved));
        when(examSessionRepository.findByExamScheduleId(32L)).thenReturn(List.of(mathSession));
        when(studentEnrollmentRepository.findAll()).thenReturn(List.of(mathEnroll, newItEnroll));

        // Publish trả 409 do thiếu IT001
        BusinessException pubEx = assertThrows(BusinessException.class,
                () -> lifecycleService.publishSchedule(32L, "admin"));
        assertEquals(409, pubEx.getCode());

        // Thiếu lý do trả về nháp -> 400
        BusinessException blankReasonEx = assertThrows(BusinessException.class,
                () -> lifecycleService.returnToDraft(32L, "   ", "admin"));
        assertEquals(400, blankReasonEx.getCode());

        // Trả về DRAFT thành công với lý do và audit log
        when(examScheduleRepository.save(any(ExamSchedule.class))).thenAnswer(inv -> inv.getArgument(0));
        ExamSchedule returned = lifecycleService.returnToDraft(32L, "Thiếu môn IT001 sau khi bổ sung sinh viên", "admin");

        assertEquals("DRAFT", returned.getStatus());
        assertFalse(returned.isLocked());
        assertNull(returned.getApprovedBy());
        assertNull(returned.getApprovedAt());
        verify(auditWriter).recordDiff(eq("RETURN_TO_DRAFT"), eq("ExamSchedule#32"),
                anyMap(), argThat(after -> after instanceof java.util.Map<?, ?> fields
                        && String.valueOf(fields.get("reason")).contains("IT001")));
        verify(emailNotificationService, never()).sendPublicationNotification(anyLong());
    }

    @Test
    @DisplayName("Phase 3.2: Lịch PUBLISHED không được dùng return-to-draft (409), phải dùng quy trình mở khóa")
    void publishedScheduleCannotUseReturnToDraft() {
        ExamSchedule published = ExamSchedule.builder()
                .id(30L).academicTerm("HK1_2026").status("PUBLISHED").isLocked(true).build();
        when(examScheduleRepository.findByIdForUpdate(30L)).thenReturn(Optional.of(published));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> lifecycleService.returnToDraft(30L, "Thử trả nháp lịch đã khóa", "admin"));
        assertEquals(409, ex.getCode());
        assertEquals("PUBLISHED", published.getStatus());
        assertTrue(published.isLocked());
    }
}
