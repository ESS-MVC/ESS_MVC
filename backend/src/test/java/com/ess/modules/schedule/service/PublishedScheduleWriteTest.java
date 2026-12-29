package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.enums.EnrollmentType;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.schedule.entity.ExamScheduleSlotSnapshot;
import com.ess.modules.schedule.repository.ExamScheduleSlotSnapshotRepository;
import com.ess.modules.solver.optimizer.SectionMutationGuard;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentEnrollment;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.DragDropDTO;
import com.ess.modules.schedule.entity.ExamRoomStudent;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.SubjectRepository;
import com.ess.modules.student.service.StudentService;
import com.ess.modules.auth.dto.TokenDTO;
import com.ess.modules.auth.service.AuthSessionService;
import com.ess.mvc.MvcSessionAuthenticationFilter;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.mockito.Mockito.doReturn;

@SpringBootTest
@AutoConfigureMockMvc
class PublishedScheduleWriteTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoSpyBean
    private AuthSessionService authSessions;

    @Autowired
    private ExamScheduleRepository examScheduleRepository;

    @Autowired
    private ExamSessionRepository examSessionRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private SubjectRepository subjectRepository;

    @Autowired
    private InvigilatorRepository invigilatorRepository;

    @Autowired
    private StudentRegistrationRepository studentRegistrationRepository;

    @Autowired
    private ExamRoomStudentRepository examRoomStudentRepository;

    @Autowired
    private SeatingRollCallService seatingRollCallService;

    @Autowired
    private ExamScheduleService examScheduleService;

    @Autowired
    private ScheduleLifecycleService scheduleLifecycleService;

    @Autowired
    private StudentService studentService;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired private StudentRepository students;
    @Autowired private StudentEnrollmentRepository enrollments;
    @Autowired private ExamTimeframeConfigRepository timeframes;
    @Autowired private ExamScheduleSlotSnapshotRepository slotSnapshots;
    @Autowired private SectionMutationGuard sectionGuard;

    /** Only the native MVC HTTP published-write regression needs this actual V2 fixture. */
    private record CampusFixture(SeededFixture base, Long studentId, Long enrollmentId, Long sectionId,
                                 Long timeframeId, String term) {}

    private CampusFixture createCampusDraftFixture() {
        return new TransactionTemplate(transactionManager).execute(tx -> {
            // Same mutation gate as production, committed before seating in a separate transaction.
            sectionGuard.lockBeforeReads();
            String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
            String term = "PW_" + suffix;
            String studentCode = "PWS" + suffix;
            String sectionCode = "PWC" + suffix;
            String classGroup = "CNTT-K46";
            String fullName = "Synthetic Published Student";
            LocalDate date = LocalDate.of(2042, 2, 11);
            Long facultyId = jdbcTemplate.queryForObject(
                    "SELECT id FROM faculties WHERE BINARY code=BINARY 'CNTT'", Long.class);
            assertNotNull(facultyId);

            var timeframe = ExamTimeframeConfig.builder().startDate(date).endDate(date)
                    .requiredSlots(4).build();
            for (int slot = 1; slot <= 4; slot++) {
                timeframe.getSlots().add(ExamSlotConfig.builder().timeframeConfig(timeframe)
                        .slotNumber(slot).label("Published QA slot " + slot)
                        .startTime(LocalTime.of(7 + (slot - 1) * 3, 0)).durationMinutes(90)
                        .bufferMinutes(15).enabled(true).build());
            }
            timeframes.saveAndFlush(timeframe);
            var room = roomRepository.saveAndFlush(Room.builder()
                    .roomCode("PWR" + suffix).capacity(40).roomType("STANDARD").building("A")
                    .floor(1).isActive(true).build());
            var subject = subjectRepository.saveAndFlush(Subject.builder()
                    .subjectCode("PWM" + suffix).subjectName("Synthetic Published Essay")
                    .faculty("CNTT").examFormat("ESSAY").specialRoomRequirement("NONE")
                    .isGeneral(false).defaultDuration(90).expectedStudents(1).build());
            var first = invigilatorRepository.saveAndFlush(Invigilator.builder()
                    .teacherCode("PWG1" + suffix).fullName("Synthetic Proctor One")
                    .facultyId(facultyId).departmentId(9101L).maxDutySlots(8).isActive(true).build());
            var second = invigilatorRepository.saveAndFlush(Invigilator.builder()
                    .teacherCode("PWG2" + suffix).fullName("Synthetic Proctor Two")
                    .facultyId(facultyId).departmentId(9102L).maxDutySlots(8).isActive(true).build());

            // Canonical V33 roster, not invented session metadata. Written exams aggregate
            // within subject/faculty and deliberately have no direct-teacher/section snapshot.
            var student = students.saveAndFlush(Student.builder().studentCode(studentCode)
                    .fullName(fullName).className(classGroup).faculty("CNTT").build());
            var enrollment = enrollments.saveAndFlush(StudentEnrollment.builder()
                    .student(student).studentCode(studentCode).subjectCode(subject.getSubjectCode())
                    .subjectName(subject.getSubjectName()).subjectFaculty("CNTT")
                    .courseClassCode(sectionCode).semesterId(term).enrollmentType(EnrollmentType.REGULAR)
                    .isEligible(true).build());
            assertEquals(1, jdbcTemplate.update("""
                    INSERT INTO course_sections(term_code,subject_id,organizing_faculty_id,course_class_code)
                    VALUES (?,?,?,?)
                    """, term, subject.getId(), facultyId, sectionCode));
            Long sectionId = jdbcTemplate.queryForObject("""
                    SELECT id FROM course_sections WHERE term_code=? AND subject_id=?
                    AND organizing_faculty_id=? AND course_class_code=?
                    """, Long.class, term, subject.getId(), facultyId, sectionCode);
            assertNotNull(sectionId);
            assertEquals(1, jdbcTemplate.update("""
                    UPDATE student_enrollments SET course_section_id=? WHERE id=? AND course_section_id IS NULL
                    """, sectionId, enrollment.getId()));

            var schedule = examScheduleRepository.saveAndFlush(ExamSchedule.builder()
                    .academicTerm(term).organizingFacultyId(facultyId)
                    .requestedSubjectCodes(subject.getSubjectCode()).policyVersion(2).status("DRAFT")
                    .isLocked(false).fitnessScore(95.0).startDate(date).endDate(date).build());
            var session = examSessionRepository.saveAndFlush(ExamSession.builder().examSchedule(schedule)
                    .subject(subject).room(room).examDate(date).timeSlot(1).durationMinutes(90)
                    .organizingFacultyIdSnapshot(facultyId)
                    .invigilators(new java.util.ArrayList<>(List.of(first, second))).build());
            var registration = studentRegistrationRepository.saveAndFlush(StudentRegistration.builder()
                    .mssv(studentCode).fullName(fullName).classGroup(classGroup).faculty("CNTT")
                    .major("CNTT").examSession(session).build());
            session.getRegistrations().add(registration);

            // Prove this fixture actually satisfies the production roster, 9 HC, timeframe,
            // scope and current occupancy checks. Failure rolls back the entire fixture.
            sectionGuard.verifyCandidate(schedule, List.of(session), true);
            return new CampusFixture(new SeededFixture(schedule, room, subject, session, registration,
                    List.of(first, second)), student.getId(), enrollment.getId(), sectionId, timeframe.getId(), term);
        });
    }

    private void markCampusFixturePublished(CampusFixture fixture) {
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            sectionGuard.lockBeforeReads();
            var schedule = examScheduleRepository.findByIdForUpdate(fixture.base().schedule().getId()).orElseThrow();
            var timeframe = timeframes.findTopByOrderByIdDesc().orElseThrow();
            assertEquals(fixture.timeframeId(), timeframe.getId());
            // This test prepares the same immutable published clock while intentionally
            // retaining its original direct state setup (publication itself is not under test).
            for (var slot : timeframe.getSlots()) {
                slotSnapshots.save(ExamScheduleSlotSnapshot.builder().scheduleId(schedule.getId())
                        .slotNumber(slot.getSlotNumber()).label(slot.getLabel()).startTime(slot.getStartTime())
                        .durationMinutes(slot.getDurationMinutes()).bufferMinutes(slot.getBufferMinutes())
                        .enabled(slot.isEnabled()).build());
            }
            slotSnapshots.flush();
            schedule.setStatus("PUBLISHED");
            schedule.setLocked(true);
            examScheduleRepository.saveAndFlush(schedule);
        });
    }

    private void cleanupCampusFixture(CampusFixture fixture) {
        if (fixture == null) return;
        var f = fixture.base();
        new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            sectionGuard.lockBeforeReads();
            // Exact owned IDs only, in FK order. Do not swallow cleanup failures.
            int seats = jdbcTemplate.update("DELETE FROM exam_room_students WHERE exam_session_id=?", f.session().getId());
            assertTrue(seats == 0 || seats == 1);
            assertEquals(1, jdbcTemplate.update("DELETE FROM student_registrations WHERE id=? AND exam_session_id=?",
                    f.registration().getId(), f.session().getId()));
            assertEquals(2, jdbcTemplate.update("DELETE FROM session_invigilators WHERE session_id=?", f.session().getId()));
            assertEquals(1, jdbcTemplate.update("DELETE FROM exam_sessions WHERE id=? AND exam_schedule_id=?",
                    f.session().getId(), f.schedule().getId()));
            int snapshots = jdbcTemplate.update("DELETE FROM exam_schedule_slot_snapshots WHERE schedule_id=?", f.schedule().getId());
            assertTrue(snapshots == 0 || snapshots == 4);
            assertEquals(1, jdbcTemplate.update("DELETE FROM exam_schedules WHERE id=? AND academic_term=?",
                    f.schedule().getId(), fixture.term()));
            assertEquals(1, jdbcTemplate.update("DELETE FROM student_enrollments WHERE id=? AND course_section_id=?",
                    fixture.enrollmentId(), fixture.sectionId()));
            assertEquals(1, jdbcTemplate.update("DELETE FROM course_sections WHERE id=? AND term_code=? AND subject_id=?",
                    fixture.sectionId(), fixture.term(), f.subject().getId()));
            assertEquals(1, jdbcTemplate.update("DELETE FROM students WHERE id=?", fixture.studentId()));
            for (var teacher : f.invigilators()) {
                assertEquals(1, jdbcTemplate.update("DELETE FROM invigilators WHERE id=?", teacher.getId()));
            }
            assertEquals(1, jdbcTemplate.update("DELETE FROM subjects WHERE id=?", f.subject().getId()));
            assertEquals(1, jdbcTemplate.update("DELETE FROM rooms WHERE id=?", f.room().getId()));
            assertEquals(4, jdbcTemplate.update("DELETE FROM exam_slot_configs WHERE timeframe_id=?", fixture.timeframeId()));
            assertEquals(1, jdbcTemplate.update("DELETE FROM exam_timeframe_configs WHERE id=?", fixture.timeframeId()));
        });
    }

    private record SeededFixture(
            ExamSchedule schedule,
            Room room,
            Subject subject,
            ExamSession session,
            StudentRegistration registration,
            List<Invigilator> invigilators
    ) {}

    private SeededFixture createDraftFixture(String status, boolean locked) {
        String suffix = UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        ExamSchedule schedule = examScheduleRepository.save(ExamSchedule.builder()
                .academicTerm("P1_" + suffix)
                .status(status)
                .isLocked(locked)
                .fitnessScore(95.0)
                .build());
        Room room = roomRepository.save(Room.builder()
                .roomCode("R" + suffix)
                .capacity(40)
                .roomType("THEORY")
                .building("A")
                .floor(1)
                .isActive(true)
                .build());
        Subject subject = subjectRepository.save(Subject.builder()
                .subjectCode("SUB" + suffix)
                .subjectName("Mon P1 " + suffix)
                .faculty("CNTT")
                .examFormat("ESSAY")
                .specialRoomRequirement("NONE")
                .isGeneral(false)
                .defaultDuration(90)
                .expectedStudents(10)
                .build());
        Invigilator gv1 = invigilatorRepository.save(Invigilator.builder()
                .teacherCode("GV1_" + suffix)
                .fullName("Giám thị 1 " + suffix).facultyId(1L).departmentId(9101L)
                .maxDutySlots(8)
                .isActive(true)
                .build());
        Invigilator gv2 = invigilatorRepository.save(Invigilator.builder()
                .teacherCode("GV2_" + suffix)
                .fullName("Giám thị 2 " + suffix).facultyId(1L).departmentId(9102L)
                .maxDutySlots(8)
                .isActive(true)
                .build());
        ExamSession session = examSessionRepository.save(ExamSession.builder()
                .examSchedule(schedule)
                .subject(subject)
                .room(room)
                .examDate(LocalDate.of(2026, 12, 22))
                .timeSlot(1)
                .durationMinutes(90)
                .invigilators(new java.util.ArrayList<>(List.of(gv1, gv2)))
                .build());
        StudentRegistration reg = studentRegistrationRepository.save(StudentRegistration.builder()
                .mssv("SV" + suffix)
                .fullName("Nguyễn Văn An")
                .classGroup("CNTT-K46")
                .major("CNTT")
                .examSession(session)
                .build());
        return new SeededFixture(schedule, room, subject, session, reg, List.of(gv1, gv2));
    }

    private void cleanupFixture(SeededFixture f) {
        if (f == null) return;
        try {
            examRoomStudentRepository.deleteAll(
                    examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(f.session().getId()));
        } catch (Exception ignored) {}
        try {
            studentRegistrationRepository.deleteById(f.registration().getId());
        } catch (Exception ignored) {}
        try {
            examSessionRepository.deleteById(f.session().getId());
        } catch (Exception ignored) {}
        try {
            examScheduleRepository.deleteById(f.schedule().getId());
        } catch (Exception ignored) {}
        try {
            roomRepository.deleteById(f.room().getId());
        } catch (Exception ignored) {}
        try {
            subjectRepository.deleteById(f.subject().getId());
        } catch (Exception ignored) {}
        if (f.invigilators() != null) {
            for (Invigilator inv : f.invigilators()) {
                try {
                    invigilatorRepository.deleteById(inv.getId());
                } catch (Exception ignored) {}
            }
        }
    }

    @Test
    @DisplayName("Phase 1.1: PUT /students/{id} trên lịch PUBLISHED phải trả 409 và giữ nguyên SBD/ghế ở cả hai bảng")
    void studentEditCannotChangePublishedSeat() throws Exception {
        CampusFixture fixture = createCampusDraftFixture();
        SeededFixture f = fixture.base();
        try {
            // Sinh SBD khi còn DRAFT
            seatingRollCallService.generateSeatingForScheduleRoom(f.schedule().getId(), f.room().getId());

            // Chuyển sang PUBLISHED & locked
            markCampusFixturePublished(fixture);

            StudentRegistration beforeReg = studentRegistrationRepository.findById(f.registration().getId()).orElseThrow();
            assertNotNull(beforeReg.getSbd());
            assertTrue(beforeReg.getSbd().endsWith("_001"));
            assertEquals(1, beforeReg.getSeatNumber());

            UpdateStudentRegistrationRequest req = UpdateStudentRegistrationRequest.builder()
                    .source("REGISTRATION")
                    .registrationId(beforeReg.getId()).scheduleId(f.schedule().getId()).semesterId(fixture.term())
                    .mssv(beforeReg.getMssv())
                    .fullName(beforeReg.getFullName())
                    .classGroup(beforeReg.getClassGroup())
                    .subjectCode(f.subject().getSubjectCode())
                    .sbd("QA_CHECK_777")
                    .seatNumber(77)
                    .build();

            // Preserve the service boundary (including direct crafted seat/SBD requests).
            BusinessException rejection = assertThrows(BusinessException.class,
                    () -> studentService.updateRegistration(beforeReg.getId(), req));
            assertEquals(409, rejection.getCode());

            // The MVC boundary uses a server-owned identity and CSRF; seat/SBD
            // parameters are deliberately not bindable. The published row is still immutable.
            String access = "qa-published-write-" + UUID.randomUUID();
            doReturn(java.util.Optional.of(new AuthSessionService.ActivePrincipal("khaothi", "ROLE_EXAM_OFFICER")))
                    .when(authSessions).authenticateAccess(access);
            MockHttpSession session = new MockHttpSession();
            session.setAttribute(MvcSessionAuthenticationFilter.class.getName() + ".tokens",
                    TokenDTO.builder().accessToken(access).refreshToken("not-used").build());
            MockHttpServletResponse response = mockMvc.perform(post(
                            "/mvc/students/{mssv}/entries/REGISTRATION/{id}/edit", beforeReg.getMssv(), beforeReg.getId())
                            .session(session).with(csrf())
                            .param("fullName", beforeReg.getFullName()).param("classGroup", beforeReg.getClassGroup())
                            .param("sbd", "QA_CHECK_777").param("seatNumber", "77"))
                    .andReturn().getResponse();

            assertEquals(409, response.getStatus());

            StudentRegistration registration = studentRegistrationRepository.findById(beforeReg.getId()).orElseThrow();
            List<ExamRoomStudent> roomStudents = examRoomStudentRepository
                    .findByExamSessionIdOrderBySeatNumberAsc(f.session().getId());
            assertEquals(1, roomStudents.size());
            ExamRoomStudent roomStudent = roomStudents.get(0);

            assertEquals(1, registration.getSeatNumber());
            assertEquals(registration.getSbd(), roomStudent.getSbdCode());
            assertEquals(1, roomStudent.getSeatNumber());
            assertTrue(registration.getSbd().endsWith("_001"));
        } finally {
            cleanupCampusFixture(fixture);
        }
    }

    @Test
    @DisplayName("Phase 1.1: Chặn sinh SBD trên APPROVED và chặn xóa ca/kéo thả/sinh SBD trên ARCHIVED (403)")
    void approvedAndArchivedSchedulesRejectMutations() {
        SeededFixture approved = createDraftFixture("APPROVED", false);
        SeededFixture archived = createDraftFixture("ARCHIVED", false);
        try {
            BusinessException approvedRoomEx = assertThrows(BusinessException.class,
                    () -> seatingRollCallService.generateSeatingForScheduleRoom(
                            approved.schedule().getId(), approved.room().getId()));
            assertEquals(403, approvedRoomEx.getCode());

            BusinessException approvedSessionEx = assertThrows(BusinessException.class,
                    () -> seatingRollCallService.autoSortAndGenerateSbd(approved.session().getId()));
            assertEquals(403, approvedSessionEx.getCode());

            BusinessException archivedSeatingEx = assertThrows(BusinessException.class,
                    () -> seatingRollCallService.generateSeatingForScheduleRoom(
                            archived.schedule().getId(), archived.room().getId()));
            assertEquals(403, archivedSeatingEx.getCode());

            BusinessException archivedDeleteEx = assertThrows(BusinessException.class,
                    () -> examScheduleService.deleteSession(archived.schedule().getId(), archived.session().getId()));
            assertEquals(403, archivedDeleteEx.getCode());

            DragDropDTO moveReq = DragDropDTO.builder()
                    .sessionId(archived.session().getId())
                    .targetRoomId(archived.room().getId())
                    .targetDate(LocalDate.of(2026, 12, 23))
                    .targetTimeSlot(2)
                    .build();
            BusinessException archivedMoveEx = assertThrows(BusinessException.class,
                    () -> examScheduleService.moveSession(moveReq));
            assertEquals(403, archivedMoveEx.getCode());
        } finally {
            cleanupFixture(approved);
            cleanupFixture(archived);
        }
    }

    @Test
    @DisplayName("Waited profile-only update preserves the newly committed seat and SBD in both tables")
    void concurrentStudentEditAfterSeatingCommitPreservesFreshSeatAndSbd() throws Exception {
        SeededFixture f = createDraftFixture("DRAFT", false);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch seatingWritten = new CountDownLatch(1);
        CountDownLatch releaseSeating = new CountDownLatch(1);
        try {
            Future<?> writer = pool.submit(() -> new TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
                examScheduleRepository.findByIdForUpdate(f.schedule().getId()).orElseThrow();
                seatingRollCallService.generateSeatingForScheduleRoom(f.schedule().getId(), f.room().getId());
                seatingWritten.countDown();
                try {
                    assertTrue(releaseSeating.await(12, TimeUnit.SECONDS), "test never released seating commit");
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new AssertionError(ex);
                }
            }));
            assertTrue(seatingWritten.await(10, TimeUnit.SECONDS), "seating writer failed before holding parent lock");
            assertNull(studentRegistrationRepository.findById(f.registration().getId()).orElseThrow().getSbd(),
                    "another transaction must not see uncommitted SBD yet");

            String name = "Updated name during seating";
            var editor = pool.submit(() -> studentService.updateRegistration(
                    f.registration().getId(), UpdateStudentRegistrationRequest.builder()
                            .registrationId(f.registration().getId()).scheduleId(f.schedule().getId())
                            .mssv(f.registration().getMssv()).fullName(name)
                            .source("REGISTRATION").build()));

            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(7);
            boolean waiting = false;
            while (System.nanoTime() < deadline) {
                Integer waits = jdbcTemplate.queryForObject(
                        "SELECT COUNT(*) FROM performance_schema.data_lock_waits w "
                                + "JOIN performance_schema.data_locks l ON l.ENGINE_LOCK_ID = w.REQUESTING_ENGINE_LOCK_ID "
                                + "WHERE l.OBJECT_SCHEMA = DATABASE() AND l.OBJECT_NAME = 'exam_schedules'", Integer.class);
                if (waits != null && waits > 0) {
                    waiting = true;
                    break;
                }
                assertFalse(editor.isDone(), "editor completed before the seating writer released schedule lock");
                Thread.sleep(50);
            }
            assertTrue(waiting, "editor did not wait on the held parent lock in MySQL");
            releaseSeating.countDown();
            writer.get(15, TimeUnit.SECONDS);
            var response = editor.get(15, TimeUnit.SECONDS);

            StudentRegistration reg = studentRegistrationRepository.findById(f.registration().getId()).orElseThrow();
            List<ExamRoomStudent> room = examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(f.session().getId());
            assertEquals(1, room.size());
            assertNotNull(reg.getSbd());
            assertTrue(reg.getSbd().endsWith("_001"));
            assertEquals(1, reg.getSeatNumber());
            assertEquals(reg.getSbd(), response.getSbd());
            assertEquals(reg.getSbd(), room.getFirst().getSbdCode());
            assertEquals(reg.getSeatNumber(), room.getFirst().getSeatNumber());
            assertEquals(name, reg.getFullName());
            assertEquals(name, room.getFirst().getFullName());
        } finally {
            releaseSeating.countDown();
            pool.shutdownNow();
            pool.awaitTermination(15, TimeUnit.SECONDS);
            cleanupFixture(f);
        }
    }

    @Test
    @DisplayName("Phase 1.1: Cập nhật SV đồng thời với publish không làm lệch hai bảng và không mutation sau khóa")
    void concurrentStudentEditAndPublishKeepBothTablesConsistent() throws Exception {
        SeededFixture f = createDraftFixture("DRAFT", false);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            // This non-general subject requires both synthetic proctors to belong to its faculty (HC-06).
            Long facultyId = jdbcTemplate.queryForObject(
                    "SELECT id FROM faculties WHERE code = ?", Long.class, f.subject().getFaculty());
            assertNotNull(facultyId, "fixture subject must reference the canonical faculty catalog");
            for (Invigilator invigilator : f.invigilators()) {
                invigilator.setFacultyId(facultyId);
                invigilatorRepository.save(invigilator);
            }
            seatingRollCallService.generateSeatingForScheduleRoom(f.schedule().getId(), f.room().getId());

            // Chuyển sang APPROVED để sẵn sàng publish
            ExamSchedule sched = examScheduleRepository.findById(f.schedule().getId()).orElseThrow();
            sched.setStatus("APPROVED");
            examScheduleRepository.save(sched);

            CountDownLatch ready = new CountDownLatch(2);
            CountDownLatch start = new CountDownLatch(1);

            Future<Throwable> publishFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    scheduleLifecycleService.publishSchedule(f.schedule().getId(), "admin");
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });

            Future<Throwable> editFuture = pool.submit(() -> {
                ready.countDown();
                start.await(5, TimeUnit.SECONDS);
                try {
                    studentService.updateRegistration(
                            f.registration().getId(),
                            UpdateStudentRegistrationRequest.builder()
                                    .mssv(f.registration().getMssv())
                                    .fullName("Tên Bị Sửa Đồng Thời")
                                    .sbd("RACE_SBD_999")
                                    .seatNumber(99)
                                    .build()
                    );
                    return null;
                } catch (Throwable t) {
                    return t;
                }
            });

            assertTrue(ready.await(5, TimeUnit.SECONDS));
            start.countDown();

            Throwable publishErr = publishFuture.get(15, TimeUnit.SECONDS);
            Throwable editErr = editFuture.get(15, TimeUnit.SECONDS);

            assertNull(publishErr, "Publish không được lỗi: " + publishErr);
            assertInstanceOf(BusinessException.class, editErr);
            assertEquals(409, ((BusinessException) editErr).getCode());

            StudentRegistration regAfter = studentRegistrationRepository.findById(f.registration().getId()).orElseThrow();
            List<ExamRoomStudent> roomStudents = examRoomStudentRepository
                    .findByExamSessionIdOrderBySeatNumberAsc(f.session().getId());
            assertEquals(1, roomStudents.size());
            assertEquals(regAfter.getSbd(), roomStudents.get(0).getSbdCode());
            assertEquals(regAfter.getSeatNumber(), roomStudents.get(0).getSeatNumber());
            assertNotEquals("RACE_SBD_999", regAfter.getSbd());
        } finally {
            pool.shutdownNow();
            cleanupFixture(f);
        }
    }
}
