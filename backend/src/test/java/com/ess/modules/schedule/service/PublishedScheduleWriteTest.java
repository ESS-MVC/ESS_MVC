package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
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
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

@SpringBootTest
@AutoConfigureMockMvc
class PublishedScheduleWriteTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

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
    @WithMockUser(username = "khaothi", roles = "EXAM_OFFICER")
    @DisplayName("Phase 1.1: PUT /students/{id} trên lịch PUBLISHED phải trả 409 và giữ nguyên SBD/ghế ở cả hai bảng")
    void studentEditCannotChangePublishedSeat() throws Exception {
        SeededFixture f = createDraftFixture("DRAFT", false);
        try {
            // Sinh SBD khi còn DRAFT
            seatingRollCallService.generateSeatingForScheduleRoom(f.schedule().getId(), f.room().getId());

            // Chuyển sang PUBLISHED & locked
            ExamSchedule sched = examScheduleRepository.findById(f.schedule().getId()).orElseThrow();
            sched.setStatus("PUBLISHED");
            sched.setLocked(true);
            examScheduleRepository.save(sched);

            StudentRegistration beforeReg = studentRegistrationRepository.findById(f.registration().getId()).orElseThrow();
            assertNotNull(beforeReg.getSbd());
            assertTrue(beforeReg.getSbd().endsWith("_001"));
            assertEquals(1, beforeReg.getSeatNumber());

            UpdateStudentRegistrationRequest req = UpdateStudentRegistrationRequest.builder()
                    .mssv(beforeReg.getMssv())
                    .fullName(beforeReg.getFullName())
                    .classGroup(beforeReg.getClassGroup())
                    .subjectCode(f.subject().getSubjectCode())
                    .sbd("QA_CHECK_777")
                    .seatNumber(77)
                    .build();

            MockHttpServletResponse response = mockMvc.perform(put("/students/" + beforeReg.getId())
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(objectMapper.writeValueAsString(req)))
                    .andReturn()
                    .getResponse();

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
            cleanupFixture(f);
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
