package com.ess.modules.schedule.service;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamScheduleSlotSnapshot;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamScheduleSlotSnapshotRepository;
import com.ess.modules.schedule.repository.ScheduleUnlockRequestRepository;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import com.ess.modules.student.repository.StudentEnrollmentRepository;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.service.StudentScheduleCache;
import com.ess.modules.student.service.impl.StudentExamFilter;
import com.ess.modules.student.service.impl.StudentExamMapper;
import com.ess.modules.student.service.impl.StudentExamScheduleQueryService;
import com.ess.modules.student.service.impl.StudentExamSemesterResolver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PublishedSlotTimeTest {

    @Mock private ExamScheduleRepository examScheduleRepository;
    @Mock private ScheduleUnlockRequestRepository unlockRequestRepository;
    @Mock private ExamTimeframeConfigRepository timeframeConfigRepository;
    @Mock private ExamScheduleSlotSnapshotRepository slotSnapshotRepository;
    @Mock private StudentRegistrationRepository studentRegistrationRepository;
    @Mock private StudentEnrollmentRepository studentEnrollmentRepository;

    @AfterEach
    void resetStaticResolver() {
        ExamSlotTimeResolver.setSnapshotRepository(null);
    }

    @Test
    @DisplayName("Phase 2.2: Công bố ca 07:30 rồi đổi cấu hình thành 07:10 -> truy vấn mặc định, có bộ lọc và giờ mốc 48h/24h vẫn trả 07:30 – 09:00")
    void publishedScheduleKeepsImmutable0730SlotTimeAfterConfigChangesTo0710() {
        ExamTimeframeConfig originalConfig = ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 21))
                .endDate(LocalDate.of(2027, 1, 3))
                .slots(List.of(
                        ExamSlotConfig.builder().slotNumber(1).label("Ca 1")
                                .startTime(LocalTime.of(7, 30)).durationMinutes(90).bufferMinutes(15).enabled(true).build()
                ))
                .build();

        ExamSchedule schedule = ExamSchedule.builder()
                .id(30L)
                .academicTerm("HK1_2026")
                .status("PENDING_APPROVAL")
                .isLocked(false)
                .startDate(LocalDate.of(2026, 12, 21))
                .endDate(LocalDate.of(2027, 1, 3))
                .build();

        List<ExamScheduleSlotSnapshot> persistedSnapshots = new ArrayList<>();
        var approved = SchedulePublicationTermGuardTest.state(30L, "HK1_2026", "APPROVED");
        when(examScheduleRepository.lockOfficialSelectionTermKeyspace()).thenReturn(List.of(approved));
        when(examScheduleRepository.lockPublicationState(30L)).thenReturn(Optional.of(approved));
        when(examScheduleRepository.findById(30L)).thenReturn(Optional.of(schedule));
        when(examScheduleRepository.findByIdForUpdate(30L)).thenReturn(Optional.of(schedule));
        when(examScheduleRepository.save(any(ExamSchedule.class))).thenAnswer(inv -> inv.getArgument(0));
        when(timeframeConfigRepository.findAll()).thenReturn(List.of(originalConfig));
        when(slotSnapshotRepository.saveAll(any())).thenAnswer(inv -> {
            List<ExamScheduleSlotSnapshot> saved = inv.getArgument(0);
            persistedSnapshots.clear();
            persistedSnapshots.addAll(saved);
            return saved;
        });
        when(slotSnapshotRepository.existsByScheduleId(30L)).thenAnswer(inv -> !persistedSnapshots.isEmpty());
        when(slotSnapshotRepository.findByScheduleIdOrderBySlotNumberAsc(30L))
                .thenAnswer(inv -> List.copyOf(persistedSnapshots));

        // 1. Duyệt và công bố khi cấu hình đang là 07:30
        ScheduleLifecycleService lifecycleService = new ScheduleLifecycleService(
                examScheduleRepository, unlockRequestRepository,
                org.mockito.Mockito.mock(LifecycleSuccessAuditWriter.class));
        lifecycleService.setExamTimeframeConfigRepository(timeframeConfigRepository);
        lifecycleService.setSlotSnapshotRepository(slotSnapshotRepository);

        lifecycleService.approveSchedule(30L, "admin");
        lifecycleService.publishSchedule(30L, "admin");
        assertEquals(1, persistedSnapshots.size());
        assertEquals(LocalTime.of(7, 30), persistedSnapshots.get(0).getStartTime());

        // 2. Đổi cấu hình khung giờ hiện hành thành 07:10
        ExamTimeframeConfig updatedConfig = ExamTimeframeConfig.builder()
                .id(1L)
                .startDate(LocalDate.of(2026, 12, 21))
                .endDate(LocalDate.of(2027, 1, 3))
                .slots(List.of(
                        ExamSlotConfig.builder().slotNumber(1).label("Ca 1")
                                .startTime(LocalTime.of(7, 10)).durationMinutes(90).bufferMinutes(15).enabled(true).build()
                ))
                .build();
        when(timeframeConfigRepository.findAll()).thenReturn(List.of(updatedConfig));
        ExamSlotTimeResolver.setSnapshotRepository(slotSnapshotRepository);

        // 3. Truy vấn cổng sinh viên mặc định và có bộ lọc đều phải trả 07:30 – 09:00
        Subject math = Subject.builder().id(1L).subjectCode("MATH101").subjectName("Giải tích 1").faculty("CNTT").build();
        Room room = Room.builder().id(5L).roomCode("A8101").building("A").capacity(40).build();
        ExamSession session = ExamSession.builder()
                .id(64L)
                .examSchedule(schedule)
                .subject(math)
                .room(room)
                .examDate(LocalDate.of(2026, 12, 21))
                .timeSlot(1)
                .durationMinutes(90)
                .build();
        StudentRegistration reg = StudentRegistration.builder()
                .id(167L)
                .mssv("4651050001")
                .fullName("Nguyễn Văn An")
                .sbd("HK126_A8101_001")
                .seatNumber(1)
                .examSession(session)
                .build();

        when(studentRegistrationRepository.findWithInvigilatorsByMssv("4651050001")).thenReturn(List.of(reg));
        when(studentEnrollmentRepository.findByStudentCode("4651050001")).thenReturn(List.of());

        StudentExamFilter examFilter = new StudentExamFilter();
        StudentExamScheduleQueryService queryService = new StudentExamScheduleQueryService(
                studentRegistrationRepository,
                studentEnrollmentRepository,
                examScheduleRepository,
                timeframeConfigRepository,
                new StudentScheduleCache(),
                new StudentExamMapper(),
                examFilter,
                new StudentExamSemesterResolver(examScheduleRepository, examFilter)
        );

        List<StudentPersonalExamDTO> defaultList = queryService.getMyExamSchedule("4651050001");
        List<StudentPersonalExamDTO> filteredBySlotAndSubject = queryService.getMyExamSchedule(
                "4651050001", null, null, null, 1, "MATH101", null, null);
        List<StudentPersonalExamDTO> filteredByDate = queryService.getMyExamSchedule(
                "4651050001", null, null, "2026-12-21", null, null, null, null);

        assertEquals(1, defaultList.size());
        assertEquals("07:30 – 09:00", defaultList.get(0).getTimeRange());
        assertEquals("07:30 – 09:00", filteredBySlotAndSubject.get(0).getTimeRange());
        assertEquals("07:30 – 09:00", filteredByDate.get(0).getTimeRange());

        // 4. Lịch GV, file xuất, mốc 48h & nhắc 24h (đều dùng ExamSlotTimeResolver) vẫn nhận 07:30 – 09:00
        Map<Integer, ExamSlotConfig> resolvedPublished =
                ExamSlotTimeResolver.resolveSlotConfigs(timeframeConfigRepository, schedule);
        LocalTime[] bounds = ExamSlotTimeResolver.resolveTimeBounds(1, 90, resolvedPublished);
        assertEquals(LocalTime.of(7, 30), bounds[0]);
        assertEquals(LocalTime.of(9, 0), bounds[1]);
        assertEquals("Ca 1 (07:30-09:00)", ExamSlotTimeResolver.formatTimeSlot(1, 90, resolvedPublished));

        // 5. Lịch mới chưa có bản chụp sẽ dùng cấu hình hiện hành 07:10 – 08:40
        ExamSchedule newDraft = ExamSchedule.builder()
                .id(31L).academicTerm("HK1_2026").status("DRAFT")
                .startDate(LocalDate.of(2026, 12, 21)).endDate(LocalDate.of(2027, 1, 3)).build();
        Map<Integer, ExamSlotConfig> resolvedNew =
                ExamSlotTimeResolver.resolveSlotConfigs(timeframeConfigRepository, newDraft);
        assertEquals("07:10 – 08:40", ExamSlotTimeResolver.formatTimeRange(1, 90, resolvedNew));
        verify(slotSnapshotRepository, never()).findByScheduleIdOrderBySlotNumberAsc(31L);
    }

    @Test
    void returnedDraftUsesCurrentSlotAndReapprovalReplacesFrozenTime() {
        ExamSchedule schedule = ExamSchedule.builder().id(44L).academicTerm("HK1_2027").status("APPROVED")
                .startDate(LocalDate.of(2027, 1, 4)).endDate(LocalDate.of(2027, 1, 6)).build();
        ExamTimeframeConfig live = ExamTimeframeConfig.builder()
                .startDate(schedule.getStartDate()).endDate(schedule.getEndDate())
                .slots(List.of(ExamSlotConfig.builder().slotNumber(1).startTime(LocalTime.of(7, 10))
                        .durationMinutes(90).enabled(true).build())).build();
        List<ExamScheduleSlotSnapshot> persisted = new ArrayList<>(List.of(ExamScheduleSlotSnapshot.builder()
                .scheduleId(44L).slotNumber(1).startTime(LocalTime.of(7, 30)).durationMinutes(90).enabled(true).build()));
        when(examScheduleRepository.findByIdForUpdate(44L)).thenReturn(Optional.of(schedule));
        when(examScheduleRepository.save(any(ExamSchedule.class))).thenAnswer(inv -> inv.getArgument(0));
        when(timeframeConfigRepository.findAll()).thenReturn(List.of(live));
        when(slotSnapshotRepository.findByScheduleIdOrderBySlotNumberAsc(44L))
                .thenAnswer(inv -> List.copyOf(persisted));
        doAnswer(inv -> {
            persisted.clear();
            return null;
        }).when(slotSnapshotRepository).deleteByScheduleId(44L);
        when(slotSnapshotRepository.saveAll(any())).thenAnswer(inv -> {
            List<ExamScheduleSlotSnapshot> rows = inv.getArgument(0);
            persisted.addAll(rows);
            return rows;
        });

        ScheduleLifecycleService lifecycleService = new ScheduleLifecycleService(
                examScheduleRepository, unlockRequestRepository,
                org.mockito.Mockito.mock(LifecycleSuccessAuditWriter.class));
        lifecycleService.setExamTimeframeConfigRepository(timeframeConfigRepository);
        lifecycleService.setSlotSnapshotRepository(slotSnapshotRepository);
        assertEquals(LocalTime.of(7, 30), ExamSlotTimeResolver.resolveSlotConfigs(
                slotSnapshotRepository, timeframeConfigRepository, schedule).get(1).getStartTime());

        lifecycleService.returnToDraft(44L, "Replan exam slots", "admin");
        assertEquals("DRAFT", schedule.getStatus());
        assertTrue(persisted.isEmpty());
        assertEquals(LocalTime.of(7, 10), ExamSlotTimeResolver.resolveSlotConfigs(
                slotSnapshotRepository, timeframeConfigRepository, schedule).get(1).getStartTime());
        lifecycleService.submitForApproval(44L, "officer");
        lifecycleService.approveSchedule(44L, "admin");
        assertEquals(1, persisted.size());
        assertEquals(LocalTime.of(7, 10), persisted.getFirst().getStartTime());
    }
}
