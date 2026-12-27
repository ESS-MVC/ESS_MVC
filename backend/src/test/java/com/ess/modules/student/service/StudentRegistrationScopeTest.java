package com.ess.modules.student.service;

import com.ess.common.enums.EnrollmentType;
import com.ess.common.exception.BusinessException;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.helper.StudentFlagClassifier;
import com.ess.modules.student.service.helper.StudentImportHelper;
import com.ess.modules.student.service.impl.StudentServiceImpl;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.Spy;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class StudentRegistrationScopeTest {

    @Mock private StudentRepository studentRepository;
    @Mock private StudentEnrollmentRepository studentEnrollmentRepository;
    @Mock private StudentRegistrationRepository registrationRepository;
    @Mock private SubjectRepository subjectRepository;
    @Mock private ExamScheduleRepository examScheduleRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private EntityManager entityManager;

    @Spy private StudentImportHelper importHelper = new StudentImportHelper();
    @Spy private StudentFlagClassifier flagClassifier = new StudentFlagClassifier();
    @Spy private StudentMapper studentMapper = new StudentMapper();

    @InjectMocks
    private StudentServiceImpl studentService;

    @BeforeEach
    void injectEntityManager() {
        ReflectionTestUtils.setField(studentService, "entityManager", entityManager);
    }

    private ExamScheduleRepository.PublicationState lockRow(ExamSchedule schedule) {
        return new ExamScheduleRepository.PublicationState() {
            public Long getId() { return schedule.getId(); }
            public String getAcademicTerm() { return schedule.getAcademicTerm(); }
            public String getStatus() { return schedule.getStatus(); }
            public Number getLockedFlag() { return schedule.isLocked() ? 1 : 0; }
        };
    }

    @Test
    void demographicEditRefreshesAssignedSeatAfterVerifiedParentLock() {
        ExamSchedule draft = ExamSchedule.builder().id(44L).academicTerm("HK1_2026").status("DRAFT").build();
        ExamSession session = ExamSession.builder().id(77L).examSchedule(draft).build();
        StudentRegistration stale = StudentRegistration.builder().id(910L).mssv("QA910").fullName("Before")
                .examSession(session).build();
        when(registrationRepository.findById(910L)).thenReturn(Optional.of(stale));
        when(examScheduleRepository.lockPublicationState(44L)).thenReturn(Optional.of(lockRow(draft)));
        doAnswer(inv -> {
            assertEquals("Before", stale.getFullName(), "refresh must occur before changing managed values");
            stale.setSbd("HK1_R77_001");
            stale.setSeatNumber(1);
            return null;
        }).when(entityManager).refresh(stale, LockModeType.PESSIMISTIC_WRITE);
        when(registrationRepository.save(stale)).thenReturn(stale);

        StudentDTO edited = studentService.updateRegistration(910L, UpdateStudentRegistrationRequest.builder()
                .mssv("QA910").fullName("Corrected").registrationId(910L).scheduleId(44L).build());

        assertEquals("Corrected", edited.getFullName());
        assertEquals("HK1_R77_001", edited.getSbd());
        assertEquals(1, edited.getSeatNumber());
        var order = inOrder(registrationRepository, examScheduleRepository, entityManager);
        order.verify(registrationRepository).findById(910L);
        order.verify(examScheduleRepository).lockPublicationState(44L);
        order.verify(entityManager).refresh(stale, LockModeType.PESSIMISTIC_WRITE);
        order.verify(registrationRepository).save(stale);
    }

    @Test
    @DisplayName("Phase 1.2: Một MSSV, một môn, hai học kỳ và hai phương án giữ đúng registrationId và phạm vi")
    void preservesPublishedRegistrationAndDistinctTermsAcrossMultipleSchedules() {
        Subject math = Subject.builder().subjectCode("MATH101").subjectName("Giải tích 1").build();

        ExamSchedule publishedSched = ExamSchedule.builder()
                .id(30L).academicTerm("HK1_2026").status("PUBLISHED").isLocked(true).build();
        ExamSchedule draftSched = ExamSchedule.builder()
                .id(31L).academicTerm("HK1_2026").status("DRAFT").isLocked(false).build();

        ExamSession publishedSession = ExamSession.builder()
                .id(64L).examSchedule(publishedSched).subject(math).build();
        ExamSession draftSession = ExamSession.builder()
                .id(65L).examSchedule(draftSched).subject(math).build();

        Long expectedRegistrationId = 167L;
        StudentRegistration publishedReg = StudentRegistration.builder()
                .id(expectedRegistrationId)
                .mssv("4651050001")
                .fullName("Nguyễn Văn An")
                .sbd("HK126_A8101_001")
                .seatNumber(1)
                .examSession(publishedSession)
                .build();
        StudentRegistration draftReg = StudentRegistration.builder()
                .id(175L)
                .mssv("4651050001")
                .fullName("Nguyễn Văn An")
                .sbd(null)
                .seatNumber(null)
                .examSession(draftSession)
                .build();

        Student student = Student.builder()
                .id(1L).studentCode("4651050001").fullName("Nguyễn Văn An").className("K46A").cohortYear(46).build();
        StudentEnrollment oldTermEnrollment = StudentEnrollment.builder()
                .id(167L) // Cố tình trùng ID số với registration 167
                .student(student)
                .studentCode("4651050001")
                .subjectCode("MATH101")
                .subjectName("Giải tích 1")
                .semesterId("HK2_2025")
                .enrollmentType(EnrollmentType.REGULAR)
                .build();
        StudentEnrollment currentTermEnrollment = StudentEnrollment.builder()
                .id(200L)
                .student(student)
                .studentCode("4651050001")
                .subjectCode("MATH101")
                .subjectName("Giải tích 1")
                .semesterId("HK1_2026")
                .enrollmentType(EnrollmentType.RETAKE)
                .build();

        when(registrationRepository.findAll()).thenReturn(List.of(publishedReg, draftReg));
        when(studentEnrollmentRepository.findAll()).thenReturn(List.of(oldTermEnrollment, currentTermEnrollment));
        when(subjectRepository.findBySubjectCode("MATH101")).thenReturn(Optional.of(math));

        List<StudentDTO> rows = studentService.getAllRegistrations();

        // Phải có 3 dòng: 2 registration (schedule 30 và 31) + 1 enrollment của kỳ cũ HK2_2025
        assertEquals(3, rows.size());

        StudentDTO row = rows.stream()
                .filter(r -> "REGISTRATION".equals(r.getSource()) && Long.valueOf(30L).equals(r.getScheduleId()))
                .findFirst()
                .orElseThrow();

        assertEquals(expectedRegistrationId, row.getId());
        assertEquals(expectedRegistrationId, row.getRegistrationId());
        assertEquals(200L, row.getEnrollmentId());
        assertEquals("HK1_2026", row.getSemesterId());
        assertEquals("PUBLISHED", row.getScheduleStatus());
        assertEquals("HK126_A8101_001", row.getSbd());
        assertTrue(row.isRetake());

        StudentDTO oldTermRow = rows.stream()
                .filter(r -> "ENROLLMENT".equals(r.getSource()) && "HK2_2025".equals(r.getSemesterId()))
                .findFirst()
                .orElseThrow();
        assertEquals(167L, oldTermRow.getEnrollmentId());
        assertNull(oldTermRow.getRegistrationId());
        assertNull(oldTermRow.getScheduleId());
    }

    @Test
    @DisplayName("Phase 1.2: Cập nhật registration ở HK1_2026 không sửa nhầm enrollment của kỳ HK2_2025 dù trùng ID số")
    void updateRegistrationDoesNotTouchOtherSemesterEnrollmentWithSameNumericId() {
        Subject math = Subject.builder().subjectCode("MATH101").subjectName("Giải tích 1").build();
        ExamSchedule draftSched = ExamSchedule.builder()
                .id(31L).academicTerm("HK1_2026").status("DRAFT").isLocked(false).build();
        ExamSession draftSession = ExamSession.builder()
                .id(65L).examSchedule(draftSched).subject(math).build();

        StudentRegistration draftReg = StudentRegistration.builder()
                .id(167L)
                .mssv("4651050001")
                .fullName("Nguyễn Văn An")
                .sbd("HK126_A101_001")
                .seatNumber(1)
                .examSession(draftSession)
                .build();

        Student student = Student.builder()
                .id(1L).studentCode("4651050001").fullName("Nguyễn Văn An").className("K46A").build();
        StudentEnrollment oldTermEnrollment = StudentEnrollment.builder()
                .id(167L) // Trùng số ID với draftReg
                .student(student)
                .studentCode("4651050001")
                .subjectCode("MATH101")
                .semesterId("HK2_2025")
                .enrollmentType(EnrollmentType.REGULAR)
                .build();
        StudentEnrollment currentTermEnrollment = StudentEnrollment.builder()
                .id(200L)
                .student(student)
                .studentCode("4651050001")
                .subjectCode("MATH101")
                .semesterId("HK1_2026")
                .enrollmentType(EnrollmentType.REGULAR)
                .build();

        when(registrationRepository.findById(167L)).thenReturn(Optional.of(draftReg));
        when(examScheduleRepository.lockPublicationState(31L)).thenReturn(Optional.of(lockRow(draftSched)));
        when(registrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentRepository.findByStudentCode("4651050001")).thenReturn(Optional.of(student));
        when(studentRepository.save(any(Student.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentEnrollmentRepository.findByStudentCode("4651050001"))
                .thenReturn(List.of(oldTermEnrollment, currentTermEnrollment));
        when(studentEnrollmentRepository.save(any(StudentEnrollment.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdateStudentRegistrationRequest req = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050001")
                .fullName("Nguyễn Văn An (Sửa)")
                .subjectCode("MATH101")
                .enrollmentType(EnrollmentType.RETAKE)
                .note("Đổi cờ kỳ HK1_2026")
                .build();

        StudentDTO updated = studentService.updateRegistration(167L, req);

        assertEquals(167L, updated.getRegistrationId());
        assertEquals(200L, updated.getEnrollmentId());
        assertEquals("HK1_2026", updated.getSemesterId());
        // Enrollment kỳ cũ HK2_2025 KHÔNG bị sửa
        assertEquals(EnrollmentType.REGULAR, oldTermEnrollment.getEnrollmentType());
        assertNull(oldTermEnrollment.getFlagReason());
        // Enrollment kỳ hiện tại HK1_2026 ĐƯỢC sửa
        assertEquals(EnrollmentType.RETAKE, currentTermEnrollment.getEnrollmentType());
        verify(studentEnrollmentRepository, never()).save(oldTermEnrollment);
        verify(studentEnrollmentRepository).save(currentTermEnrollment);
    }

    @Test
    @DisplayName("Phase 1.2: Không dùng findFirst() khi còn nhiều enrollment khác kỳ mà không chỉ định phạm vi")
    void rejectsAmbiguousEnrollmentScopeWithoutSemesterOrEnrollmentId() {
        StudentRegistration regWithoutSchedule = StudentRegistration.builder()
                .id(300L)
                .mssv("4651050001")
                .fullName("Nguyễn Văn An")
                .build();
        StudentEnrollment e1 = StudentEnrollment.builder()
                .id(10L).studentCode("4651050001").subjectCode("MATH101").semesterId("HK1_2025").build();
        StudentEnrollment e2 = StudentEnrollment.builder()
                .id(11L).studentCode("4651050001").subjectCode("MATH101").semesterId("HK1_2026").build();

        when(registrationRepository.findById(300L)).thenReturn(Optional.of(regWithoutSchedule));
        when(registrationRepository.save(any(StudentRegistration.class))).thenAnswer(inv -> inv.getArgument(0));
        when(studentEnrollmentRepository.findByStudentCode("4651050001")).thenReturn(List.of(e1, e2));

        UpdateStudentRegistrationRequest req = UpdateStudentRegistrationRequest.builder()
                .mssv("4651050001")
                .fullName("Nguyễn Văn An")
                .subjectCode("MATH101")
                .enrollmentType(EnrollmentType.RETAKE)
                .build();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> studentService.updateRegistration(300L, req));
        assertEquals(409, ex.getCode());
    }
}
