package com.ess.mvc.portal;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.service.StudentScheduleCache;
import com.ess.modules.student.service.impl.StudentExamFilter;
import com.ess.modules.student.service.impl.StudentExamMapper;
import com.ess.modules.student.service.impl.StudentExamScheduleQueryService;
import com.ess.modules.student.service.impl.StudentExamSemesterResolver;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StudentExamScheduleCrossTermTest {
    private static final String STUDENT = "TEST0001";
    private static final String HK1 = "HK1 2026-2027";
    private static final String HK2 = "HK2 2026-2027";
    private final StudentRegistrationRepository registrations = mock(StudentRegistrationRepository.class);
    private final StudentEnrollmentRepository enrollments = mock(StudentEnrollmentRepository.class);
    private final ExamScheduleRepository schedules = mock(ExamScheduleRepository.class);
    private final ExamTimeframeConfigRepository timeframes = mock(ExamTimeframeConfigRepository.class);
    private final StudentScheduleCache cache = new StudentScheduleCache();
    private final StudentExamFilter filter = new StudentExamFilter();
    private final StudentExamScheduleQueryService query = new StudentExamScheduleQueryService(
            registrations, enrollments, schedules, timeframes, cache, new StudentExamMapper(),
            filter, new StudentExamSemesterResolver(schedules, filter));

    @Test
    void sameStudentAndSubjectAreRegularInFirstTermAndRetakeInSecondTermRegardlessOfInputOrder() {
        var first = registration(1L, HK1, "T1-001", "P101", 1, "PUBLISHED");
        var second = registration(2L, HK2, "T2-044", "P202", 4, "PUBLISHED");
        var unpublished = registration(3L, HK1, "DRAFT-1", "P100", 1, "DRAFT");
        when(registrations.findWithInvigilatorsByMssv(STUDENT)).thenReturn(List.of(second, unpublished, first));

        var regular = enrollment(" hk1 2026-2027 ", EnrollmentType.REGULAR);
        var retake = enrollment(HK2, EnrollmentType.RETAKE);
        when(enrollments.findByStudentCode(STUDENT)).thenReturn(List.of(regular, retake));

        assertExam(HK1, EnrollmentType.REGULAR, "T1-001", "P101", 1);
        assertExam(HK2, EnrollmentType.RETAKE, "T2-044", "P202", 4);

        cache.evictAll();
        when(enrollments.findByStudentCode(STUDENT)).thenReturn(List.of(retake, regular));
        assertExam(HK2, EnrollmentType.RETAKE, "T2-044", "P202", 4);
        assertExam(HK1, EnrollmentType.REGULAR, "T1-001", "P101", 1);
    }

    @Test
    void missingEnrollmentForOneTermDoesNotBorrowSpecialTypeFromOtherTerm() {
        when(registrations.findWithInvigilatorsByMssv(STUDENT))
                .thenReturn(List.of(registration(1L, HK1, "T1-001", "P101", 1, "PUBLISHED")));
        when(enrollments.findByStudentCode(STUDENT)).thenReturn(List.of(enrollment(HK2, EnrollmentType.RETAKE)));
        assertExam(HK1, EnrollmentType.REGULAR, "T1-001", "P101", 1);
    }

    private void assertExam(String term, EnrollmentType type, String sbd, String room, int seat) {
        assertThat(query.getMyExamSchedule(STUDENT, term, null, null, null, null, null, null))
                .singleElement().satisfies(exam -> {
                    assertThat(exam.getAcademicTerm()).isEqualTo(term);
                    assertThat(exam.getEnrollmentType()).isEqualTo(type);
                    assertThat(exam.getSbd()).isEqualTo(sbd);
                    assertThat(exam.getRoomCode()).isEqualTo(room);
                    assertThat(exam.getSeatNumber()).isEqualTo(seat);
                });
    }

    private StudentEnrollment enrollment(String term, EnrollmentType type) {
        return StudentEnrollment.builder().studentCode(STUDENT).subjectCode(" mh01 ")
                .semesterId(term).enrollmentType(type).build();
    }

    private StudentRegistration registration(long id, String term, String sbd, String room, int seat, String status) {
        var schedule = ExamSchedule.builder().id(id).academicTerm(term).status(status).build();
        var session = ExamSession.builder().id(id).examSchedule(schedule)
                .subject(Subject.builder().subjectCode("MH01").subjectName("Môn thử nghiệm").build())
                .room(Room.builder().roomCode(room).build())
                .examDate(LocalDate.of(2027, 1, 6)).timeSlot(1).durationMinutes(60).build();
        return StudentRegistration.builder().id(id).mssv(STUDENT).examSession(session).sbd(sbd).seatNumber(seat).build();
    }
}
