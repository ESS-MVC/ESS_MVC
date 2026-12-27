package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.constraint.service.TimeframePolicy;
import com.ess.modules.lecturer.dto.BusyTimeDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.service.ExamBusyTimeSnapshot;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.room.repository.RoomRepository;
import com.ess.modules.schedule.dto.*;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.mapper.ScheduleMatrixMapper;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.solver.validator.Conflict;
import com.ess.modules.solver.validator.HardConstraintValidator;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.entity.Subject;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
@RequiredArgsConstructor
@Slf4j
public class ExamScheduleServiceImpl implements ExamScheduleService {

    private final ExamScheduleRepository examScheduleRepository;
    private final ExamSessionRepository examSessionRepository;
    private final RoomRepository roomRepository;
    private final HardConstraintValidator hardConstraintValidator;
    private final ScheduleMatrixMapper matrixMapper;

    private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    private LifecycleSuccessAuditWriter mutationAuditWriter;
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private SeatingRollCallService seatingRollCallService;
    private com.ess.modules.student.service.StudentScheduleCache studentScheduleCache;
    private ScheduleEditPolicy scheduleEditPolicy = new ScheduleEditPolicy();
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;
    @org.springframework.beans.factory.annotation.Autowired(required=false)
    private com.ess.modules.schedule.proposal.CoProposalLifecycleHook coProposalLifecycle;

    private TimeframePolicy timeframePolicy = new TimeframePolicy();

    @Autowired(required = false)
    public void setTimeframePolicy(TimeframePolicy timeframePolicy) {
        if (timeframePolicy != null) {
            this.timeframePolicy = timeframePolicy;
        }
    }

    @Autowired(required = false)
    public void setScheduleEditPolicy(ScheduleEditPolicy scheduleEditPolicy) {
        if (scheduleEditPolicy != null) {
            this.scheduleEditPolicy = scheduleEditPolicy;
        }
    }

    @Autowired(required = false)
    public void setStudentScheduleCache(com.ess.modules.student.service.StudentScheduleCache studentScheduleCache) {
        this.studentScheduleCache = studentScheduleCache;
    }

    @Autowired(required = false)
    public void setLecturerBusyTimeRepository(LecturerBusyTimeRepository lecturerBusyTimeRepository) {
        this.lecturerBusyTimeRepository = lecturerBusyTimeRepository;
    }

    @Autowired
    public void setMutationAuditWriter(LifecycleSuccessAuditWriter mutationAuditWriter) {
        this.mutationAuditWriter = mutationAuditWriter;
    }

    @Autowired(required = false)
    public void setExamTimeframeConfigRepository(ExamTimeframeConfigRepository examTimeframeConfigRepository) {
        this.examTimeframeConfigRepository = examTimeframeConfigRepository;
    }

    @Autowired(required = false)
    public void setSeatingRollCallService(SeatingRollCallService seatingRollCallService) {
        this.seatingRollCallService = seatingRollCallService;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ScheduleSummaryDTO> listSchedules() {
        return examScheduleRepository.findAll().stream()
                .sorted(Comparator.comparing(ExamSchedule::getId, Comparator.nullsLast(Comparator.reverseOrder())))
                .map(schedule -> matrixMapper.toSummary(
                        schedule,
                        examSessionRepository.countByExamScheduleId(schedule.getId())))
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    public ScheduleMatrixDTO getScheduleMatrix(Long scheduleId) {
        ExamSchedule schedule = examScheduleRepository.findById(scheduleId)
                .orElseThrow(
                        () -> new ResourceNotFoundException("Không tìm thấy phương án lịch thi với mã: " + scheduleId));

        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(scheduleId);
        Map<Long, Integer> studentCounts = new HashMap<>();
        List<Long> sessionIds = sessions.stream().map(ExamSession::getId).filter(Objects::nonNull).toList();
        if (!sessionIds.isEmpty()) {
            // Populate metadata of the existing managed sessions (preserving their original order).
            // Student counts are scalar rows; do not hydrate registration entities for a matrix GET.
            examSessionRepository.fetchMatrixMetadata(scheduleId);
            for (Object[] row : examSessionRepository.countMatrixRegistrations(sessionIds)) {
                studentCounts.put((Long) row[0], Math.toIntExact(((Number) row[1]).longValue()));
            }
        }
        Map<Integer, ExamSlotConfig> slotConfigs =
                ExamSlotTimeResolver.resolveSlotConfigs(examTimeframeConfigRepository, schedule);
        List<MatrixSlotDTO> slots = extractSortedSlots(sessions, slotConfigs);
        List<MatrixRoomDTO> rooms = collectSortedRooms(sessions);
        List<MatrixSessionDTO> mappedSessions = sessions.stream()
                .map(session -> session.getId() == null
                        ? matrixMapper.toMatrixSession(session)
                        : matrixMapper.toMatrixSession(session, studentCounts.getOrDefault(session.getId(), 0)))
                .toList();

        return ScheduleMatrixDTO.builder()
                .scheduleId(schedule.getId())
                .academicTerm(schedule.getAcademicTerm())
                .status(schedule.getStatus())
                .locked(schedule.isLocked() || "PUBLISHED".equalsIgnoreCase(schedule.getStatus()))
                .slots(slots)
                .rooms(rooms)
                .sessions(mappedSessions)
                .build();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public DragDropResultDTO moveSession(DragDropDTO req) {
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        if (req.getSessionId() == null || req.getTargetRoomId() == null || req.getTargetDate() == null) {
            throw new BusinessException("Thông tin ca thi và vị trí phòng/ngày đích không được để trống.");
        }

        // Lock the same parent used by publish, unlock and seating before reading mutable state.
        // A scalar lookup avoids loading an obsolete parent entity while waiting for the lock.
        Optional<Long> parentId = examSessionRepository.findScheduleIdBySessionId(req.getSessionId());
        ExamSchedule lockedParent = parentId.map(id -> examScheduleRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + id)))
                .orElse(null);
        ExamSession movingSession = examSessionRepository.findById(req.getSessionId())
                .orElseThrow(
                        () -> new ResourceNotFoundException("Không tìm thấy ca thi với mã: " + req.getSessionId()));

        ExamSchedule parentSchedule = lockedParent != null ? lockedParent : movingSession.getExamSchedule();
        if (lockedParent != null && (movingSession.getExamSchedule() == null
                || !Objects.equals(movingSession.getExamSchedule().getId(), lockedParent.getId()))) {
            throw new BusinessException(HttpStatus.CONFLICT.value(), "Ca thi không còn thuộc lịch thi đã chọn.");
        }
        scheduleEditPolicy.requireEditable(parentSchedule, HttpStatus.FORBIDDEN.value(),
                "Lịch thi đang chờ phê duyệt, đã phê duyệt, đã công bố, đã lưu trữ hoặc khóa cứng (Read-only), không thể thay đổi vị trí ca thi.");

        if (sectionMutation != null)
            com.ess.modules.solver.optimizer.SectionScheduleGuard.requireCampusWrite(parentSchedule);

        Room targetRoom = roomRepository.findById(req.getTargetRoomId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy phòng thi đích với mã: " + req.getTargetRoomId()));

        Room previousRoom = movingSession.getRoom();
        boolean roomChanged = previousRoom == null || !Objects.equals(previousRoom.getId(), targetRoom.getId());
        boolean samePlacement = !roomChanged && Objects.equals(movingSession.getExamDate(), req.getTargetDate())
                && movingSession.getTimeSlot() == req.getTargetTimeSlot();
        if (!samePlacement && !targetRoom.isActive()) {
            return DragDropResultDTO.builder()
                    .moved(false)
                    .message("Không thể chuyển ca thi vào phòng không hoạt động.")
                    .conflicts(List.of(Conflict.builder()
                            .conflictType("ROOM_INACTIVE")
                            .sessionId1(movingSession.getId())
                            .description("Phòng thi đích " + targetRoom.getRoomCode() + " đang không hoạt động.")
                            .isHardConstraint(true)
                            .build()))
                    .build();
        }

        List<ExamSession> otherSessions;
        Map<Long, List<DragPeerRegistrationRow>> peerRegistrationRows = Map.of();
        if (lockedParent != null) {
            // All peers and their projected rows are read only AFTER the same parent lock.
            DragValidationSnapshot snapshot = snapshotDragValidationPeers(lockedParent, movingSession.getId());
            otherSessions = snapshot.peers();
            peerRegistrationRows = snapshot.registrations();
        } else {
            // Preserve the legacy/no-parent path's original full validation.
            List<ExamSession> peerSessions = (parentSchedule != null && parentSchedule.getId() != null)
                    ? examSessionRepository.findByExamScheduleId(parentSchedule.getId())
                    : examSessionRepository.findAll();
            otherSessions = peerSessions.stream()
                    .filter(session -> !Objects.equals(session.getId(), movingSession.getId()))
                    .toList();
        }

        List<BusyTimeDTO> busyTimes = loadBusyTimes();
        List<Conflict> conflicts = new ArrayList<>(lockedParent != null
                ? hardConstraintValidator.validateMandatoryDragDrop(
                        movingSession, req.getTargetDate(), req.getTargetTimeSlot(), targetRoom,
                        otherSessions, busyTimes, peerRegistrationRows, this::resolveDragConflictNames)
                : busyTimes.isEmpty()
                        ? hardConstraintValidator.validateDragDrop(
                                movingSession, req.getTargetDate(), req.getTargetTimeSlot(), targetRoom, otherSessions)
                        : hardConstraintValidator.validateDragDrop(
                                movingSession, req.getTargetDate(), req.getTargetTimeSlot(), targetRoom, otherSessions,
                                busyTimes));

        var timeframe = examTimeframeConfigRepository == null ? null
                : examTimeframeConfigRepository.findTopByOrderByIdDesc().orElse(null);
        conflicts.addAll(timeframePolicy.validateSlot(req.getTargetDate(), req.getTargetTimeSlot(), timeframe,
                movingSession.getId(), ConfiguredExamPlacement.requiredDuration(movingSession)));
        if (conflicts.stream().noneMatch(c -> "TIMEFRAME_OUT_OF_RANGE".equals(c.getConflictType()))) {
            validateOwnScheduleRange(parentSchedule, movingSession.getId(), req.getTargetDate())
                    .ifPresent(conflicts::add);
        }

        if (!conflicts.isEmpty()) {
            return DragDropResultDTO.builder()
                    .moved(false)
                    .message("Không thể chuyển ca thi do phát sinh xung đột lịch thi.")
                    .conflicts(conflicts)
                    .build();
        }

        if (com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(parentSchedule)) {
            if (sectionMutation == null || !sectionMutation.enabled())
                throw new BusinessException(HttpStatus.CONFLICT.value(), "Chưa kích hoạt guard chỉnh ca V2.");
            try {
                sectionMutation.validateMove(movingSession,targetRoom,req.getTargetDate(),req.getTargetTimeSlot());
            } catch (BusinessException denied) {
                return DragDropResultDTO.builder().moved(false).message(denied.getMessage())
                        .conflicts(List.of(Conflict.builder().conflictType("SECTION_OR_INTERVAL")
                                .description(denied.getMessage()).sessionId1(movingSession.getId()).isHardConstraint(true).build())).build();
            }
        }
        if (samePlacement) {
            return DragDropResultDTO.builder().moved(true)
                    .message("Ca thi đã ở vị trí yêu cầu.")
                    .session(matrixMapper.toMatrixSession(movingSession)).conflicts(List.of()).build();
        }
        // Capture the actual locked placement rather than reading the entity in the outer aspect.
        Map<String, Object> beforePosition = auditPosition(movingSession);

        movingSession.setExamDate(req.getTargetDate());
        movingSession.setTimeSlot(req.getTargetTimeSlot());
        movingSession.setRoom(targetRoom);
        ExamSession saved = examSessionRepository.save(movingSession);
        if (studentScheduleCache != null) {
            studentScheduleCache.evictAfterCommit();
        }

        if (roomChanged && seatingRollCallService != null && saved.getId() != null
                && saved.getRegistrations() != null
                && saved.getRegistrations().stream().anyMatch(r -> r != null && r.getSbd() != null && !r.getSbd().isBlank())) {
            examSessionRepository.flush();
            if (lockedParent != null) {
                seatingRollCallService.reseatAfterLockedRoomMove(saved, lockedParent);
            } else {
                seatingRollCallService.autoSortAndGenerateSbd(saved.getId());
            }
        }

        if (mutationAuditWriter != null) {
            mutationAuditWriter.recordDiff("DRAG_DROP_MOVE", "ExamSession#" + saved.getId(),
                    beforePosition, auditPosition(saved));
        }

        return DragDropResultDTO.builder()
                .moved(true)
                .message("Đã cập nhật vị trí ca thi thành công.")
                .session(matrixMapper.toMatrixSession(saved))
                .conflicts(List.of())
                .build();
    }

    private record DragValidationSnapshot(List<ExamSession> peers,
                                          Map<Long, List<DragPeerRegistrationRow>> registrations) {}

    private DragValidationSnapshot snapshotDragValidationPeers(ExamSchedule parent, Long movingId) {
        // These are detached validator inputs. Only the original managed moving session is ever saved.
        Map<Long, ExamSession> peers = new LinkedHashMap<>();
        for (Object[] row : examSessionRepository.findDragPeerMetadataRows(parent.getId(), movingId)) {
            Long id = (Long) row[0];
            ExamSession peer = peers.computeIfAbsent(id, ignored -> ExamSession.builder()
                    .id(id).examSchedule(parent).examDate((LocalDate) row[1])
                    .timeSlot((Integer) row[2]).durationMinutes((Integer) row[3]).status((String) row[4])
                    .room(detachedPeerRoom(row)).subject(detachedPeerSubject(row)).build());
            if (row[23] != null) {
                peer.getInvigilators().add(Invigilator.builder()
                        .id((Long) row[23]).teacherCode((String) row[24]).fullName((String) row[25])
                        .maxDutySlots((Integer) row[26]).facultyId((Long) row[27]).departmentId((Long) row[28])
                        .isActive(Boolean.TRUE.equals(row[29])).build());
            }
        }
        if (peers.isEmpty()) {
            return new DragValidationSnapshot(List.of(), Map.of());
        }
        Map<Long, List<DragPeerRegistrationRow>> registrations = new HashMap<>();
        peers.keySet().forEach(id -> registrations.put(id, new ArrayList<>()));
        for (DragPeerRegistrationRow row : examSessionRepository.findDragPeerRegistrationRows(peers.keySet())) {
            List<DragPeerRegistrationRow> roster = registrations.get(row.sessionId());
            if (roster == null) {
                throw new BusinessException(HttpStatus.CONFLICT.value(), "Danh sách ca thi đã thay đổi. Vui lòng tải lại lịch thi.");
            }
            roster.add(row);
        }

        // Per-peer PK order preserves deterministic conflict ordering without a global DB filesort.
        // Retain the typed scalar rows directly: HC01 and HC03 consume their MSSV/ID/count.
        registrations.values().forEach(roster -> roster.sort(Comparator.comparing(DragPeerRegistrationRow::registrationId)));
        return new DragValidationSnapshot(List.copyOf(peers.values()), registrations);
    }

    private Room detachedPeerRoom(Object[] row) {
        if (row[5] == null) return null;
        return Room.builder().id((Long) row[5]).roomCode((String) row[6]).capacity((Integer) row[7])
                .roomType((String) row[8]).building((String) row[9]).floor((Integer) row[10])
                .isActive(Boolean.TRUE.equals(row[11])).build();
    }

    private Subject detachedPeerSubject(Object[] row) {
        if (row[12] == null) return null;
        return Subject.builder().id((Long) row[12]).subjectCode((String) row[13]).subjectName((String) row[14])
                .faculty((String) row[15]).examFormat((String) row[16]).specialRoomRequirement((String) row[17])
                .isGeneral(Boolean.TRUE.equals(row[18])).defaultDuration((Integer) row[19])
                .expectedStudents((Integer) row[20]).responsibleDepartmentId((Long) row[21])
                .targetWeek((Integer) row[22]).build();
    }

    private Map<Long, String> resolveDragConflictNames(Set<Long> registrationIds) {
        Map<Long, String> names = new HashMap<>();
        if (registrationIds.isEmpty()) {
            return names;
        }
        for (Object[] row : examSessionRepository.findDragConflictNames(registrationIds)) {
            names.put((Long) row[0], (String) row[1]);
        }
        if (!names.keySet().containsAll(registrationIds)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(), "Danh sách thí sinh đã thay đổi. Vui lòng tải lại lịch thi.");
        }
        return names;
    }

    private static Map<String, Object> auditPosition(ExamSession session) {
        Map<String, Object> position = new LinkedHashMap<>();
        position.put("examDate", session.getExamDate() != null ? session.getExamDate().toString() : null);
        position.put("timeSlot", session.getTimeSlot());
        position.put("roomId", session.getRoom() != null ? session.getRoom().getId() : null);
        position.put("roomCode", session.getRoom() != null ? session.getRoom().getRoomCode() : null);
        return position;
    }

    private Optional<Conflict> validateOwnScheduleRange(ExamSchedule schedule, Long sessionId, LocalDate targetDate) {
        // A later global configuration cannot widen this schedule's persisted exam window.
        if (schedule == null || schedule.getStartDate() == null || schedule.getEndDate() == null
                || (!targetDate.isBefore(schedule.getStartDate()) && !targetDate.isAfter(schedule.getEndDate()))) {
            return Optional.empty();
        }
        return Optional.of(Conflict.builder()
                .conflictType("TIMEFRAME_OUT_OF_RANGE")
                .sessionId1(sessionId)
                .description("[HC-09] Ngày " + targetDate
                        + " nằm ngoài khoảng thời gian của lịch thi ("
                        + schedule.getStartDate() + " -> " + schedule.getEndDate() + ").")
                .isHardConstraint(true)
                .build());
    }

    private List<BusyTimeDTO> loadBusyTimes() {
        return ExamBusyTimeSnapshot.read(lecturerBusyTimeRepository);
    }
    private List<MatrixSlotDTO> extractSortedSlots(
            List<ExamSession> sessions,
            Map<Integer, ExamSlotConfig> slotConfigs
    ) {
        record SlotKey(LocalDate date, int slot) implements Comparable<SlotKey> {
            @Override
            public int compareTo(SlotKey o) {
                int dateCmp = this.date.compareTo(o.date);
                return dateCmp != 0 ? dateCmp : Integer.compare(this.slot, o.slot);
            }
        }
        Set<SlotKey> uniqueSlots = new TreeSet<>();
        Set<LocalDate> activeDates = new TreeSet<>();
        for (ExamSession session : sessions) {
            if (session.getExamDate() != null) {
                activeDates.add(session.getExamDate());
                uniqueSlots.add(new SlotKey(session.getExamDate(), session.getTimeSlot()));
            }
        }
        // Tạo thêm cột cho các ca bật còn trống trong những ngày có lịch để có thể kéo thả vào ca trống
        if (slotConfigs != null && !slotConfigs.isEmpty() && !activeDates.isEmpty()) {
            List<Integer> enabledSlotNums = slotConfigs.values().stream()
                    .filter(s -> s != null && s.isEnabled())
                    .map(ExamSlotConfig::getSlotNumber)
                    .sorted()
                    .toList();
            for (LocalDate date : activeDates) {
                for (int slotNum : enabledSlotNums) {
                    uniqueSlots.add(new SlotKey(date, slotNum));
                }
            }
        }
        return uniqueSlots.stream()
                .map(k -> {
                    String range = ExamSlotTimeResolver.formatTimeRange(k.slot(), 0, slotConfigs);
                    return matrixMapper.toMatrixSlot(k.date(), k.slot(), range != null && !range.isBlank() ? range : null);
                })
                .toList();
    }

    @Override
    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public void deleteSession(Long scheduleId, Long sessionId) {
        if (coProposalLifecycle != null) coProposalLifecycle.lockBeforeReads();
        if (sectionMutation != null && sectionMutation.enabled()) sectionMutation.lockBeforeReads();
        ExamSchedule schedule = scheduleEditPolicy.lockAndRequireEditable(
                examScheduleRepository,
                scheduleId,
                HttpStatus.FORBIDDEN.value(),
                "Lịch thi đang chờ phê duyệt, đã phê duyệt, đã công bố, đã lưu trữ hoặc khóa cứng, không thể xóa ca thi."
        );
        if (schedule == null) {
            throw new ResourceNotFoundException("Không tìm thấy lịch thi với mã: " + scheduleId);
        }
        if (sectionMutation != null)
            com.ess.modules.solver.optimizer.SectionScheduleGuard.requireCampusWrite(schedule);
        ExamSession session = examSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ca thi với mã: " + sessionId));
        if (session.getExamSchedule() == null || !Objects.equals(session.getExamSchedule().getId(), scheduleId)) {
            throw new ResourceNotFoundException("Ca thi ID=" + sessionId + " không thuộc lịch thi ID=" + scheduleId);
        }
        if (coProposalLifecycle != null) session = coProposalLifecycle.beforeDeleteLockedSession(scheduleId, sessionId);
        examSessionRepository.delete(session);
        evictStudentScheduleCacheAfterCommit();
        if (mutationAuditWriter != null) {
            mutationAuditWriter.record("DELETE_SESSION", "ExamSession#" + sessionId,
                    "{\"scheduleId\":" + scheduleId + ",\"sessionId\":" + sessionId + "}",
                    "{\"deleted\":true}");
        }
    }

    private void evictStudentScheduleCacheAfterCommit() {
        if (studentScheduleCache != null) {
            studentScheduleCache.evictAfterCommit();
        }
    }

    private List<MatrixRoomDTO> collectSortedRooms(List<ExamSession> sessions) {
        Map<Long, Room> roomById = new LinkedHashMap<>();
        for (Room room : roomRepository.findAll()) {
            if (room.isActive()) {
                roomById.put(room.getId(), room);
            }
        }
        for (ExamSession session : sessions) {
            if (session.getRoom() != null && session.getRoom().getId() != null) {
                roomById.putIfAbsent(session.getRoom().getId(), session.getRoom());
            }
        }
        return roomById.values().stream()
                .sorted(Comparator
                        .comparing(Room::getBuilding, Comparator.nullsLast(String::compareToIgnoreCase))
                        .thenComparing(Room::getRoomCode, Comparator.nullsLast(String::compareToIgnoreCase)))
                .map(matrixMapper::toMatrixRoom)
                .toList();
    }
}
