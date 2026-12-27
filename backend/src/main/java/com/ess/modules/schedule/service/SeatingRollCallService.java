package com.ess.modules.schedule.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.room.entity.Room;
import com.ess.modules.schedule.dto.SeatingCandidateDTO;
import com.ess.modules.schedule.entity.ExamRoomStudent;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamRoomStudentRepository;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.sql.PreparedStatement;
import java.sql.Timestamp;
import java.sql.Types;
import java.text.Collator;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;

/**
 * ESS-57 (ESS-235): Thuật toán sắp xếp từ điển A-Z tiếng Việt (Collator vi-VN)
 * theo thứ tự: Tên -> Họ & Tên đệm -> Ngày sinh -> MSSV, chia đều SV vào phòng thi <= capacity,
 * và ESS-49: xuất danh sách điểm danh phòng thi PDF/Excel với SBD ổn định.
 */
@Service
@RequiredArgsConstructor
public class SeatingRollCallService {

    public static final int MAX_SBD_SEQUENCE = StandardCandidateNumbers.MAX_SBD_SEQUENCE;
    public static final int MAX_SBD_LENGTH = StandardCandidateNumbers.MAX_SBD_LENGTH;

    private record ScheduleLockState(String status, boolean locked) {}

    private final ExamSessionRepository examSessionRepository;
    private final StudentRegistrationRepository studentRegistrationRepository;

    private ExamRoomStudentRepository examRoomStudentRepository;
    private ExamScheduleRepository examScheduleRepository;
    private RollCallDocumentBuilder rollCallDocumentBuilder = new RollCallDocumentBuilder();
    private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    private LifecycleSuccessAuditWriter roomSeatingAuditWriter;
    private com.ess.modules.student.service.StudentScheduleCache studentScheduleCache;
    private ScheduleEditPolicy scheduleEditPolicy = new ScheduleEditPolicy();
    @Autowired(required=false)
    private com.ess.modules.solver.optimizer.SectionMutationGuard sectionMutation;

    private boolean historicalReadOnly(ExamSession session) {
        return sectionMutation != null && session != null
                && !com.ess.modules.solver.optimizer.SectionScheduleGuard.isSectionPolicy(session.getExamSchedule());
    }

    private void requireCampusSeating(ExamSession session) {
        if (sectionMutation != null)
            com.ess.modules.solver.optimizer.SectionScheduleGuard.requireCampusWrite(session == null ? null : session.getExamSchedule());
    }

    @Autowired(required = false)
    public void setScheduleEditPolicy(ScheduleEditPolicy scheduleEditPolicy) {
        if (scheduleEditPolicy != null) {
            this.scheduleEditPolicy = scheduleEditPolicy;
        }
    }

    @PersistenceContext
    private EntityManager entityManager;

    @Autowired(required = false)
    public void setStudentScheduleCache(com.ess.modules.student.service.StudentScheduleCache studentScheduleCache) {
        this.studentScheduleCache = studentScheduleCache;
    }

    @Autowired
    public void setRoomSeatingAuditWriter(LifecycleSuccessAuditWriter roomSeatingAuditWriter) {
        this.roomSeatingAuditWriter = roomSeatingAuditWriter;
    }

    private void invalidateStudentScheduleCache() {
        if (studentScheduleCache != null) {
            studentScheduleCache.evictAfterCommit();
        }
    }

    @Autowired(required = false)
    public void setExamRoomStudentRepository(ExamRoomStudentRepository examRoomStudentRepository) {
        this.examRoomStudentRepository = examRoomStudentRepository;
    }

    @Autowired(required = false)
    public void setExamScheduleRepository(ExamScheduleRepository examScheduleRepository) {
        this.examScheduleRepository = examScheduleRepository;
    }

    @Autowired(required = false)
    public void setRollCallDocumentBuilder(RollCallDocumentBuilder rollCallDocumentBuilder) {
        if (rollCallDocumentBuilder != null) {
            this.rollCallDocumentBuilder = rollCallDocumentBuilder;
        }
    }

    @Autowired(required = false)
    public void setExamTimeframeConfigRepository(ExamTimeframeConfigRepository examTimeframeConfigRepository) {
        this.examTimeframeConfigRepository = examTimeframeConfigRepository;
    }

    /**
     * Tách Họ và Tên tiếng Việt thành [Tên (từ cuối), Họ & Tên đệm (phần trước)].
     */
    public String[] splitVietnameseName(String fullName) {
        return VietnameseCandidateOrdering.split(fullName);
    }

    /**
     * Sắp xếp danh sách thí sinh chuẩn A-Z tiếng Việt (Collator vi-VN):
     * Tên -> Họ & Tên đệm -> Ngày sinh (nếu có) -> MSSV.
     */
    public List<StudentRegistration> sortVietnameseAZ(List<StudentRegistration> registrations) {
        return VietnameseCandidateOrdering.sort(registrations);
    }

    /**
     * Chia đều 100% thí sinh đã sắp xếp A-Z vào danh sách phòng thi khả dụng sao cho mỗi phòng <= capacity
     * và không có thí sinh nào bị sót hay trùng phòng.
     */
    public Map<Long, List<StudentRegistration>> distributeStudentsAcrossRooms(
            List<StudentRegistration> allStudents,
            List<Room> availableRooms
    ) {
        return RoomCapacityAllocator.distribute(allStudents, availableRooms, this::sortVietnameseAZ);
    }

    @Transactional(rollbackFor = Exception.class)
    public List<SeatingCandidateDTO> generateSeatingForScheduleRoom(Long scheduleId, Long roomId) {
        return generateSeatingForScheduleRoom(scheduleId, roomId, null);
    }

    /**
     * Đọc danh sách chỗ ngồi đã lưu để xem preview trên lịch đã khóa/đã công bố,
     * hoặc dự kiến chỗ ngồi không ghi DB khi lịch còn nháp.
     */
    @Transactional(readOnly = true)
    public List<SeatingCandidateDTO> previewSeatingForScheduleRoom(Long scheduleId, Long roomId, Long sessionId) {
        if (examSessionRepository == null) {
            throw new ResourceNotFoundException("Không thể truy vấn danh sách ca thi của lịch thi.");
        }
        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(scheduleId);
        List<ExamSession> matchingSessions = sessions.stream()
                .filter(s -> s.getRoom() != null && Objects.equals(s.getRoom().getId(), roomId))
                .filter(s -> sessionId == null || Objects.equals(s.getId(), sessionId))
                .toList();
        if (matchingSessions.isEmpty()) {
            throw new ResourceNotFoundException(
                    "Không tìm thấy ca thi nào tại phòng ID=" + roomId + " trong lịch thi ID=" + scheduleId);
        }

        List<SeatingCandidateDTO> result = new ArrayList<>();
        for (ExamSession session : matchingSessions) {
            String subjectCode = sessionSubjectCode(session);
            List<StudentRegistration> authoritativeRegs = rollCallDocumentBuilder.deduplicateByMssv(session.getRegistrations());
            boolean readOnlySchedule = isSessionReadOnly(session);
            boolean usedPersistedSnapshot = false;
            if (examRoomStudentRepository != null && session.getId() != null) {
                List<ExamRoomStudent> seated = examRoomStudentRepository
                        .findByExamSessionIdOrderBySeatNumberAsc(session.getId());
                if (seated != null && !seated.isEmpty()
                        && (readOnlySchedule
                                || (session.getExamSchedule() == null && authoritativeRegs.isEmpty())
                                || isRoomStudentSnapshotInSync(seated, authoritativeRegs))) {
                    usedPersistedSnapshot = true;
                    for (ExamRoomStudent row : seated) {
                        result.add(SeatingCandidateDTO.builder()
                                .sessionId(session.getId())
                                .subjectCode(subjectCode)
                                .seatNumber(row.getSeatNumber())
                                .sbd(row.getSbdCode())
                                .mssv(row.getMssv())
                                .fullName(row.getFullName())
                                .classGroup(row.getClassGroup() != null ? row.getClassGroup() : "N/A")
                                .build());
                    }
                }
            }
            if (!usedPersistedSnapshot && !authoritativeRegs.isEmpty()) {
                List<StudentRegistration> sortedRegs = new ArrayList<>(sortVietnameseAZ(authoritativeRegs));
                sortedRegs.sort(Comparator.comparingInt(
                        (StudentRegistration r) -> (r.getSeatNumber() != null && r.getSeatNumber() > 0)
                                ? r.getSeatNumber()
                                : Integer.MAX_VALUE));
                Set<Integer> usedSeats = collectOccupiedSeats(sortedRegs);
                int nextFreeSeat = 1;
                for (StudentRegistration reg : sortedRegs) {
                    int seat;
                    if (reg.getSeatNumber() != null && reg.getSeatNumber() > 0) {
                        seat = reg.getSeatNumber();
                    } else {
                        while (!usedSeats.add(nextFreeSeat)) {
                            nextFreeSeat++;
                        }
                        seat = nextFreeSeat++;
                    }
                    result.add(SeatingCandidateDTO.builder()
                            .sessionId(session.getId())
                            .subjectCode(subjectCode)
                            .seatNumber(seat)
                            .sbd(reg.getSbd())
                            .mssv(reg.getMssv())
                            .fullName(reg.getFullName())
                            .classGroup(reg.getClassGroup() != null ? reg.getClassGroup() : "N/A")
                            .build());
                }
            }
        }
        result.sort(Comparator.comparing(SeatingCandidateDTO::getSeatNumber, Comparator.nullsLast(Comparator.naturalOrder()))
                .thenComparing(SeatingCandidateDTO::getSbd, Comparator.nullsLast(String::compareTo)));
        return result;
    }

    private Set<Integer> collectOccupiedSeats(List<StudentRegistration> registrations) {
        Set<Integer> usedSeats = new HashSet<>();
        for (StudentRegistration r : registrations) {
            if (r != null && r.getSeatNumber() != null && r.getSeatNumber() > 0) {
                usedSeats.add(r.getSeatNumber());
            }
        }
        return usedSeats;
    }

    private boolean isSessionReadOnly(ExamSession session) {
        if (session == null || session.getExamSchedule() == null) {
            return false;
        }
        ExamSchedule sched = session.getExamSchedule();
        return historicalReadOnly(session) || isScheduleNonEditable(sched.getStatus(), sched.isLocked());
    }

    @Transactional(rollbackFor = Exception.class)
    public List<SeatingCandidateDTO> generateSeatingForScheduleRoom(Long scheduleId, Long roomId, Long sessionId) {
        Optional<ScheduleLockState> lockedState = lockScheduleAndReadFreshState(scheduleId);
        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(scheduleId);
        List<ExamSession> matchingSessions = sessions.stream()
                .filter(s -> s.getRoom() != null && Objects.equals(s.getRoom().getId(), roomId))
                .filter(s -> sessionId == null || Objects.equals(s.getId(), sessionId))
                .toList();
        if (matchingSessions.isEmpty()) {
            throw new ResourceNotFoundException(
                    "Không tìm thấy ca thi nào tại phòng ID=" + roomId + " trong lịch thi ID=" + scheduleId);
        }
        if (lockedState.isPresent()) {
            assertScheduleStateEditableForSeating(lockedState.get());
        } else {
            assertScheduleEditableForSeating(matchingSessions.get(0));
        }

        matchingSessions.forEach(this::requireCampusSeating);
        List<Long> targetIds = matchingSessions.stream().map(ExamSession::getId).toList();
        List<SeatingCandidateDTO> combined = new ArrayList<>();
        Set<Long> regeneratedPeerIds = new HashSet<>();
        Set<Long> rebalancedPeerIds = new HashSet<>();
        boolean changed = false;
        for (int i = 0; i < matchingSessions.size(); i++) {
            Long tid = targetIds.get(i);
            ExamSession targetSession = (tid != null && examSessionRepository != null)
                    ? examSessionRepository.findById(tid).orElse(matchingSessions.get(i))
                    : matchingSessions.get(i);
            Set<Long> affectedPeerIds = rebalanceMultiRoomPeerSessionsIfApplicable(scheduleId, targetSession);
            changed |= !affectedPeerIds.isEmpty();
            affectedPeerIds.stream().filter(peerId -> !targetIds.contains(peerId)).forEach(rebalancedPeerIds::add);
            if (tid != null && examSessionRepository != null) {
                targetSession = examSessionRepository.findById(tid).orElse(targetSession);
            }
            String roomCode = targetSession.getRoom().getRoomCode();
            SeatingWrite targetWrite = generateAndPersistSeating(targetSession, roomCode, true);
            combined.addAll(targetWrite.candidates());
            changed |= targetWrite.changed();
            if (tid != null) {
                regeneratedPeerIds.add(tid);
            }
            for (Long peerId : affectedPeerIds) {
                if (peerId == null || targetIds.contains(peerId) || !regeneratedPeerIds.add(peerId)) {
                    continue;
                }
                ExamSession peerSession = examSessionRepository != null
                        ? examSessionRepository.findById(peerId).orElse(null)
                        : null;
                if (peerSession != null && peerSession.getRoom() != null) {
                    changed |= generateAndPersistSeating(peerSession, peerSession.getRoom().getRoomCode(), true).changed();
                }
            }
        }
        if (changed && roomSeatingAuditWriter != null) {
            roomSeatingAuditWriter.record("GENERATE_SEATING", "ExamSchedule#" + scheduleId, null,
                    "{\"roomId\":" + roomId + ",\"sessionId\":" + sessionId + ",\"rebalancedPeerSessions\":"
                            + rebalancedPeerIds.size() + "}");
        }
        invalidateStudentScheduleCache();
        return combined;
    }

    /**
     * Khi cùng một môn thi trong cùng (ngày, ca) được bố trí nhiều phòng, gọi distributeStudentsAcrossRooms()
     * để sắp xếp A-Z toàn bộ thí sinh của môn-ca đó và chia đều sang từng phòng theo sức chứa.
     */
    private Set<Long> rebalanceMultiRoomPeerSessionsIfApplicable(Long scheduleId, ExamSession targetSession) {
        if (scheduleId == null || targetSession == null || targetSession.getSubject() == null
                || targetSession.getExamDate() == null || examSessionRepository == null) {
            return Collections.emptySet();
        }
        Long subjId = targetSession.getSubject().getId();
        if (subjId == null) {
            return Collections.emptySet();
        }
        List<ExamSession> peers = examSessionRepository.findByExamScheduleId(scheduleId).stream()
                .filter(s -> s.getRoom() != null && s.getRoom().getId() != null && s.getRoom().getCapacity() > 0)
                .filter(s -> s.getSubject() != null && Objects.equals(s.getSubject().getId(), subjId))
                .filter(s -> Objects.equals(s.getExamDate(), targetSession.getExamDate())
                        && s.getTimeSlot() == targetSession.getTimeSlot())
                .sorted(Comparator.comparing(s -> s.getRoom().getRoomCode(), Comparator.nullsLast(String::compareToIgnoreCase)))
                .toList();
        if (peers.size() < 2) {
            return Collections.emptySet();
        }

        List<StudentRegistration> pooled = new ArrayList<>();
        List<Room> peerRooms = new ArrayList<>();
        Map<Long, ExamSession> sessionByRoomId = new LinkedHashMap<>();
        int totalCapacity = 0;
        for (ExamSession p : peers) {
            if (sessionByRoomId.containsKey(p.getRoom().getId())) {
                continue;
            }
            sessionByRoomId.put(p.getRoom().getId(), p);
            peerRooms.add(p.getRoom());
            totalCapacity += p.getRoom().getCapacity();
            if (p.getRegistrations() != null) {
                pooled.addAll(p.getRegistrations());
            }
        }
        if (peerRooms.size() < 2 || pooled.isEmpty() || pooled.size() > totalCapacity) {
            return Collections.emptySet();
        }

        Map<Long, List<StudentRegistration>> distributed = distributeStudentsAcrossRooms(pooled, peerRooms);
        List<long[]> reassignments = new ArrayList<>();
        Set<Long> affectedSessionIds = new LinkedHashSet<>();
        for (Map.Entry<Long, List<StudentRegistration>> entry : distributed.entrySet()) {
            ExamSession destSession = sessionByRoomId.get(entry.getKey());
            if (destSession == null || destSession.getId() == null) continue;
            for (StudentRegistration reg : entry.getValue()) {
                ExamSession prevSession = reg.getExamSession();
                if (prevSession == null || !Objects.equals(prevSession.getId(), destSession.getId())) {
                    if (reg.getId() != null) {
                        reassignments.add(new long[]{reg.getId(), destSession.getId()});
                        if (prevSession != null && prevSession.getId() != null) {
                            affectedSessionIds.add(prevSession.getId());
                        }
                        affectedSessionIds.add(destSession.getId());
                    }
                }
            }
        }
        if (!reassignments.isEmpty() && studentRegistrationRepository != null) {
            for (long[] pair : reassignments) {
                studentRegistrationRepository.reassignExamSession(pair[0], pair[1]);
            }
            for (Long affectedId : affectedSessionIds) {
                studentRegistrationRepository.clearSbdsByExamSessionId(affectedId);
                if (examRoomStudentRepository != null) {
                    examRoomStudentRepository.deleteByExamSessionId(affectedId);
                }
            }
            studentRegistrationRepository.flush();
            if (examRoomStudentRepository != null) {
                examRoomStudentRepository.flush();
            }
            if (entityManager != null) {
                entityManager.flush();
                for (ExamSession peer : peers) {
                    entityManager.refresh(peer);
                }
            }
        }
        return affectedSessionIds;
    }

    private boolean isScheduleNonEditable(String status, boolean locked) {
        return scheduleEditPolicy.isNonEditable(status, locked);
    }

    private void assertScheduleStateEditableForSeating(ScheduleLockState state) {
        if (state != null) {
            scheduleEditPolicy.requireEditable(
                    state.status(),
                    state.locked(),
                    HttpStatus.FORBIDDEN.value(),
                    "Lịch thi không ở trạng thái bản nháp (DRAFT) hoặc đã khóa cứng (Read-only), không thể xếp chỗ lại hoặc cấp đổi SBD."
            );
        }
    }

    /**
     * Dịch vụ xếp chỗ duy nhất đồng bộ cả student_registrations và exam_room_students
     * trong cùng transaction khi cập nhật hồ sơ/chỗ ngồi trên lịch DRAFT chưa khóa.
     */
    @Transactional(rollbackFor = Exception.class)
    public void syncStudentRegistrationAssignment(
            StudentRegistration registration,
            String requestedSbd,
            Integer requestedSeatNumber
    ) {
        if (registration == null) {
            return;
        }
        ExamSession session = registration.getExamSession();
        if (session != null && session.getExamSchedule() != null) {
            ExamSchedule parent = session.getExamSchedule();
            Long scheduleId = parent.getId();
            Optional<ScheduleLockState> lockedState = lockScheduleAndReadFreshState(scheduleId);
            if (lockedState.isPresent()) {
                scheduleEditPolicy.requireEditable(
                        lockedState.get().status(),
                        lockedState.get().locked(),
                        HttpStatus.CONFLICT.value(),
                        "Lịch thi không ở trạng thái bản nháp (DRAFT) hoặc đã khóa, không thể thay đổi thông tin dự thi, SBD hay số ghế."
                );
            } else {
                scheduleEditPolicy.requireEditable(
                        parent,
                        HttpStatus.CONFLICT.value(),
                        "Lịch thi không ở trạng thái bản nháp (DRAFT) hoặc đã khóa, không thể thay đổi thông tin dự thi, SBD hay số ghế."
                );
            }
        }

        requireCampusSeating(session);
        if (requestedSbd != null && !requestedSbd.isBlank()) {
            registration.setSbd(requestedSbd.trim());
        }
        if (requestedSeatNumber != null && requestedSeatNumber > 0) {
            registration.setSeatNumber(requestedSeatNumber);
        }

        studentRegistrationRepository.save(registration);

        if (examRoomStudentRepository != null && session != null && session.getId() != null) {
            // A seat allocated by the preceding parent-lock owner may not exist in
            // this transaction's older repeatable-read snapshot. Use a current row read.
            List<ExamRoomStudent> roomStudents = examRoomStudentRepository
                    .lockRowsForRegistration(session.getId(), registration.getMssv());
            if (roomStudents != null) {
                for (ExamRoomStudent ers : roomStudents) {
                    if (ers.getMssv() != null && ers.getMssv().equalsIgnoreCase(registration.getMssv())) {
                        ers.setFullName(registration.getFullName());
                        ers.setClassGroup(registration.getClassGroup() != null ? registration.getClassGroup() : "N/A");
                        if (registration.getSbd() != null && !registration.getSbd().isBlank()) {
                            ers.setSbdCode(registration.getSbd());
                        }
                        if (registration.getSeatNumber() != null && registration.getSeatNumber() > 0) {
                            ers.setSeatNumber(registration.getSeatNumber());
                        }
                        examRoomStudentRepository.save(ers);
                    }
                }
            }
        }
        invalidateStudentScheduleCache();
    }

    private void assertScheduleEditableForSeating(ExamSession session) {
        if (session == null || session.getExamSchedule() == null) {
            return;
        }
        ExamSchedule sched = session.getExamSchedule();
        assertScheduleStateEditableForSeating(new ScheduleLockState(sched.getStatus(), sched.isLocked()));
    }

    private boolean lockAndAssertSessionScheduleEditable(Long sessionId) {
        if (sessionId == null || examSessionRepository == null) {
            return false;
        }
        Optional<Long> scheduleIdOpt = examSessionRepository.findScheduleIdBySessionId(sessionId);
        if (scheduleIdOpt == null || scheduleIdOpt.isEmpty()) {
            return false;
        }
        Optional<ScheduleLockState> freshState = lockScheduleAndReadFreshState(scheduleIdOpt.get());
        if (freshState.isPresent()) {
            assertScheduleStateEditableForSeating(freshState.get());
            return true;
        }
        return false;
    }

    private void lockAndAssertScheduleEditableForSession(ExamSession session) {
        Long scheduleId = session != null && session.getExamSchedule() != null
                ? session.getExamSchedule().getId()
                : null;
        Optional<ScheduleLockState> freshState = lockScheduleAndReadFreshState(scheduleId);
        if (freshState.isPresent()) {
            assertScheduleStateEditableForSeating(freshState.get());
        } else {
            assertScheduleEditableForSeating(session);
        }
    }

    @Transactional(rollbackFor = Exception.class)
    public void generateSBD(Long sessionId, String roomCode) {
        boolean verifiedUnderLock = lockAndAssertSessionScheduleEditable(sessionId);
        ExamSession session = findSessionOrThrow(sessionId);
        if (!verifiedUnderLock) {
            lockAndAssertScheduleEditableForSession(session);
        }
        generateAndPersistSeating(session, roomCode != null ? roomCode
                : (session.getRoom() != null ? session.getRoom().getRoomCode() : "P00"));
        invalidateStudentScheduleCache();
    }

    @Transactional(rollbackFor = Exception.class)
    public List<SeatingCandidateDTO> autoSortAndGenerateSbd(Long sessionId) {
        boolean verifiedUnderLock = lockAndAssertSessionScheduleEditable(sessionId);
        ExamSession session = findSessionOrThrow(sessionId);
        if (!verifiedUnderLock) {
            lockAndAssertScheduleEditableForSession(session);
        }
        String roomCode = session.getRoom() != null && session.getRoom().getRoomCode() != null
                ? session.getRoom().getRoomCode()
                : "P00";
        List<SeatingCandidateDTO> result = generateAndPersistSeating(session, roomCode);
        invalidateStudentScheduleCache();
        return result;
    }

    /**
     * The room-move transaction already loaded the moving session under its parent lock.
     * Read that lock state freshly once, and retain the session, claim and write locks.
     */
    @Transactional(propagation = Propagation.MANDATORY, rollbackFor = Exception.class)
    public void reseatAfterLockedRoomMove(ExamSession session, ExamSchedule lockedParent) {
        if (session == null || session.getId() == null || lockedParent == null || lockedParent.getId() == null
                || session.getExamSchedule() == null
                || !Objects.equals(lockedParent.getId(), session.getExamSchedule().getId())) {
            throw new BusinessException(HttpStatus.CONFLICT.value(), "Ca thi đã đổi lịch. Vui lòng tải lại.");
        }
        ScheduleLockState fresh = lockScheduleAndReadFreshState(lockedParent.getId())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy lịch thi: " + lockedParent.getId()));
        assertScheduleStateEditableForSeating(fresh);
        String roomCode = session.getRoom() != null && session.getRoom().getRoomCode() != null
                ? session.getRoom().getRoomCode() : "P00";
        generateAndPersistSeating(session, roomCode, false, true);
        invalidateStudentScheduleCache();
    }

    @Transactional(readOnly = true)
    public List<SeatingCandidateDTO> previewSessionStudents(Long sessionId) {
        ExamSession session = findSessionOrThrow(sessionId);
        List<StudentRegistration> authoritativeRegs = rollCallDocumentBuilder.deduplicateByMssv(session.getRegistrations());
        boolean readOnlySchedule = isSessionReadOnly(session);
        String subjectCode = sessionSubjectCode(session);
        if (examRoomStudentRepository != null && session.getId() != null) {
            List<ExamRoomStudent> persisted = examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(session.getId());
            if (persisted != null && !persisted.isEmpty()
                    && (readOnlySchedule || isRoomStudentSnapshotInSync(persisted, authoritativeRegs))) {
                return persisted.stream()
                        .map(ers -> SeatingCandidateDTO.builder()
                                .sessionId(session.getId())
                                .subjectCode(subjectCode)
                                .seatNumber(ers.getSeatNumber())
                                .sbd(ers.getSbdCode())
                                .mssv(ers.getMssv())
                                .fullName(ers.getFullName())
                                .classGroup(ers.getClassGroup() != null ? ers.getClassGroup() : "N/A")
                                .build())
                        .toList();
            }
        }
        if (authoritativeRegs.isEmpty()) {
            return Collections.emptyList();
        }
        List<StudentRegistration> sorted = sortVietnameseAZ(authoritativeRegs);
        List<SeatingCandidateDTO> preview = new ArrayList<>(sorted.size());
        Set<Integer> usedSeats = collectOccupiedSeats(sorted);
        int nextFreeSeat = 1;
        for (StudentRegistration reg : sorted) {
            int seat;
            if (reg.getSeatNumber() != null && reg.getSeatNumber() > 0) {
                seat = reg.getSeatNumber();
            } else {
                while (!usedSeats.add(nextFreeSeat)) {
                    nextFreeSeat++;
                }
                seat = nextFreeSeat++;
            }
            preview.add(SeatingCandidateDTO.builder()
                    .sessionId(session.getId())
                    .subjectCode(subjectCode)
                    .seatNumber(seat)
                    .sbd(reg.getSbd())
                    .mssv(reg.getMssv())
                    .fullName(reg.getFullName())
                    .classGroup(reg.getClassGroup() != null ? reg.getClassGroup() : "N/A")
                    .build());
        }
        return preview;
    }

    private boolean isRoomStudentSnapshotInSync(
            List<ExamRoomStudent> persisted,
            List<StudentRegistration> authoritativeRegs
    ) {
        if (persisted == null || persisted.isEmpty() || persisted.size() != authoritativeRegs.size()) {
            return false;
        }
        Map<String, StudentRegistration> byMssv = new HashMap<>();
        for (StudentRegistration reg : authoritativeRegs) {
            if (reg == null || reg.getMssv() == null || reg.getMssv().isBlank()) {
                return false;
            }
            byMssv.put(reg.getMssv().trim().toUpperCase(Locale.ROOT), reg);
        }
        if (byMssv.size() != persisted.size()) {
            return false;
        }
        Set<String> seen = new HashSet<>();
        for (ExamRoomStudent ers : persisted) {
            if (ers == null || ers.getMssv() == null || ers.getMssv().isBlank()) {
                return false;
            }
            String key = ers.getMssv().trim().toUpperCase(Locale.ROOT);
            if (!seen.add(key)) {
                return false;
            }
            StudentRegistration reg = byMssv.get(key);
            if (reg == null) {
                return false;
            }
            if (!Objects.equals(normalizeNullableText(ers.getSbdCode()), normalizeNullableText(reg.getSbd()))) {
                return false;
            }
            if (reg.getSeatNumber() == null || ers.getSeatNumber() != reg.getSeatNumber()) {
                return false;
            }
            if (!Objects.equals(normalizeNullableText(ers.getFullName()), normalizeNullableText(reg.getFullName()))) {
                return false;
            }
            String regClass = reg.getClassGroup() != null && !reg.getClassGroup().isBlank() ? reg.getClassGroup().trim() : "N/A";
            String ersClass = ers.getClassGroup() != null && !ers.getClassGroup().isBlank() ? ers.getClassGroup().trim() : "N/A";
            if (!Objects.equals(regClass, ersClass)) {
                return false;
            }
        }
        return true;
    }

    private String normalizeNullableText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private void lockScheduleForSeating(Long scheduleId) {
        lockScheduleAndReadFreshState(scheduleId);
    }

    private Optional<ScheduleLockState> lockScheduleAndReadFreshState(Long scheduleId) {
        if (scheduleId == null || examScheduleRepository == null) {
            return Optional.empty();
        }
        List<Object[]> rows = examScheduleRepository.lockAndFetchScheduleState(scheduleId);
        if (rows != null && !rows.isEmpty() && rows.get(0) != null && rows.get(0).length >= 2) {
            Object[] row = rows.get(0);
            String status = row[0] != null ? row[0].toString() : null;
            boolean locked = parseBooleanColumn(row[1]);
            return Optional.of(new ScheduleLockState(status, locked));
        }
        Optional<ExamSchedule> fallback = examScheduleRepository.findByIdForUpdate(scheduleId);
        if (fallback != null && fallback.isPresent()) {
            ExamSchedule sched = fallback.get();
            return Optional.of(new ScheduleLockState(sched.getStatus(), sched.isLocked()));
        }
        return Optional.empty();
    }

    private boolean parseBooleanColumn(Object value) {
        if (value == null) {
            return false;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof Number n) {
            return n.intValue() != 0;
        }
        if (value instanceof byte[] bytes) {
            return bytes.length > 0 && bytes[0] != 0;
        }
        String text = value.toString().trim();
        return Boolean.parseBoolean(text) || "1".equals(text);
    }

    public String normalizeTermCode(String academicTerm) {
        return StandardCandidateNumbers.normalizeTermCode(academicTerm);
    }

    public String formatStandardSbd(String academicTerm, String roomCode, int sequenceNumber) {
        return StandardCandidateNumbers.format(academicTerm, roomCode, sequenceNumber);
    }

    private Set<String> collectClaimedSbdsInOtherSessions(ExamSession currentSession) {
        Set<String> claimed = new HashSet<>();
        if (currentSession == null || currentSession.getExamSchedule() == null
                || currentSession.getExamSchedule().getId() == null) {
            return claimed;
        }
        Long scheduleId = currentSession.getExamSchedule().getId();
        Long excludeSessionId = currentSession.getId() != null ? currentSession.getId() : -1L;

        // The parent schedule is locked first. Scalar FOR UPDATE queries are current reads,
        // not stale managed entities from an earlier REPEATABLE_READ snapshot. Both stored
        // and owning-session scope of room-student rows matter for legacy data.
        if (studentRegistrationRepository != null) {
            addClaimedSbds(claimed, studentRegistrationRepository.findPeerSbdCodesByScheduleIdForUpdate(
                    scheduleId, excludeSessionId));
        } else if (examSessionRepository != null) {
            // Compatibility for service instances without a registration repository.
            List<ExamSession> peers = examSessionRepository.findByExamScheduleId(scheduleId);
            if (peers != null) {
                for (ExamSession peer : peers) {
                    if (peer == null || Objects.equals(peer.getId(), currentSession.getId())
                            || peer.getRegistrations() == null) {
                        continue;
                    }
                    for (StudentRegistration registration : peer.getRegistrations()) {
                        if (registration != null) {
                            addClaimedSbd(claimed, registration.getSbd());
                        }
                    }
                }
            }
        }
        if (examRoomStudentRepository != null) {
            addClaimedSbds(claimed, examRoomStudentRepository.findPeerSbdCodesByScheduleIdForUpdate(
                    scheduleId, excludeSessionId));
            addClaimedSbds(claimed, examRoomStudentRepository.findPeerSbdCodesByOwningScheduleIdForUpdate(
                    scheduleId, excludeSessionId));
        }
        return claimed;
    }

    private void addClaimedSbds(Set<String> claimed, List<String> values) {
        if (values != null) {
            for (String value : values) {
                addClaimedSbd(claimed, value);
            }
        }
    }

    private void addClaimedSbd(Set<String> claimed, String value) {
        if (value != null && !value.isBlank()) {
            claimed.add(value.trim().toUpperCase(Locale.ROOT));
        }
    }

    private String buildSbdPrefix(ExamSession session, String roomCode) {
        String academicTerm = session != null && session.getExamSchedule() != null
                ? session.getExamSchedule().getAcademicTerm() : null;
        return StandardCandidateNumbers.prefix(academicTerm, roomCode);
    }

    private String sessionSubjectCode(ExamSession session) {
        return session != null && session.getSubject() != null ? session.getSubject().getSubjectCode() : null;
    }

    private List<SeatingCandidateDTO> generateAndPersistSeating(ExamSession session, String roomCode) {
        return generateAndPersistSeating(session, roomCode, false).candidates();
    }

    private record SeatingWrite(List<SeatingCandidateDTO> candidates, boolean changed) {}

    private SeatingWrite generateAndPersistSeating(ExamSession session, String roomCode, boolean skipUnchanged) {
        return generateAndPersistSeating(session, roomCode, skipUnchanged, false);
    }

    private SeatingWrite generateAndPersistSeating(ExamSession session, String roomCode, boolean skipUnchanged,
                                                    boolean lockedRoomMove) {
        Long scheduleId = session.getExamSchedule() != null ? session.getExamSchedule().getId() : null;
        if (!lockedRoomMove) {
            Optional<ScheduleLockState> lockedState = lockScheduleAndReadFreshState(scheduleId);
            lockedState.ifPresent(this::assertScheduleStateEditableForSeating);
        }
        requireCampusSeating(session);
        if (session.getId() != null) {
            examSessionRepository.findByIdForUpdate(session.getId());
        }
        List<StudentRegistration> sorted = sortVietnameseAZ(session.getRegistrations());
        if (session.getRoom() != null && session.getRoom().getCapacity() > 0
                && sorted.size() > session.getRoom().getCapacity()) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Số lượng thí sinh (" + sorted.size() + ") vượt quá sức chứa tối đa của phòng "
                            + roomCode + " (" + session.getRoom().getCapacity() + " chỗ). Vui lòng chia bổ sung phòng thi.");
        }
        // The roster has already been sorted and checked against the single room's
        // capacity. Allocating to that same room cannot change its order or membership.
        String academicTerm = session.getExamSchedule() != null ? session.getExamSchedule().getAcademicTerm() : null;
        Set<String> claimedSbds = collectClaimedSbdsInOtherSessions(session);

        List<String> assigned = StandardCandidateNumbers.allocate(academicTerm, roomCode, sorted.size(), claimedSbds);
        List<SeatingCandidateDTO> result = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            var reg = sorted.get(i);
            result.add(SeatingCandidateDTO.builder()
                    .sessionId(session.getId())
                    .subjectCode(sessionSubjectCode(session))
                    .seatNumber(i + 1)
                    .sbd(assigned.get(i))
                    .mssv(reg.getMssv())
                    .fullName(reg.getFullName())
                    .classGroup(reg.getClassGroup() != null ? reg.getClassGroup() : "N/A")
                    .build());
        }

        if (skipUnchanged && matchesExistingSeating(session.getId(), scheduleId, sorted, result)) {
            return new SeatingWrite(result, false);
        }

        // Only a real managed transaction can use the bulk snapshot write. The detached
        // path still uses repository saves. Keeping the registration writes managed
        // preserves Hibernate's null-SBD snapshot and unique-key-safe flush ordering.
        Session writeSession = !skipUnchanged && session.getId() != null
                && studentRegistrationRepository != null && examRoomStudentRepository != null
                && !sorted.isEmpty() && entityManager != null && TransactionSynchronizationManager.isActualTransactionActive()
                && sorted.stream().allMatch(entityManager::contains)
                ? entityManager.unwrap(Session.class) : null;
        Integer previousBatchSize = writeSession == null ? null : writeSession.getJdbcBatchSize();
        if (writeSession != null) {
            writeSession.setJdbcBatchSize(100);
        }
        try {
            persistSeatingRows(session.getId(), scheduleId, sorted, result, writeSession, lockedRoomMove);
        } finally {
            if (writeSession != null) {
                writeSession.setJdbcBatchSize(previousBatchSize);
            }
        }
        return new SeatingWrite(result, true);
    }

    private void persistSeatingRows(Long sessionId, Long scheduleId, List<StudentRegistration> sorted,
                                    List<SeatingCandidateDTO> result, Session writeSession, boolean lockedRoomMove) {
        final boolean scopedMove = lockedRoomMove && writeSession != null;
        // A true room move usually changes the prefix. Do not clear old keys unless
        // a new key can collide with any old key here under the actual DB collation.
        // Legacy, manual, and overlapping/reused keys retain the original clear/flush.
        if (studentRegistrationRepository != null && sessionId != null
                && (!scopedMove || roomMoveReusesExistingSbd(writeSession, sessionId, result))) {
            // Free old unique keys first and flush the managed null snapshot, even
            // when a registration receives the same SBD again.
            for (StudentRegistration registration : sorted) {
                registration.setSbd(null);
            }
            studentRegistrationRepository.flush();
        }
        if (examRoomStudentRepository != null && sessionId != null) {
            if (scopedMove) {
                // Already flushed the room change before entering this method. The old
                // mirror bulk-delete is synchronous on this transaction's connection.
                deletePriorRoomSnapshots(writeSession, sessionId);
            } else {
                examRoomStudentRepository.deleteByExamSessionId(sessionId);
                examRoomStudentRepository.flush();
            }
        }

        for (int i = 0; i < sorted.size(); i++) {
            StudentRegistration reg = sorted.get(i);
            SeatingCandidateDTO candidate = result.get(i);
            reg.setSeatNumber(candidate.getSeatNumber());
            reg.setSbd(candidate.getSbd());
            if (writeSession == null) {
                studentRegistrationRepository.save(reg);
                if (examRoomStudentRepository != null && sessionId != null) {
                    examRoomStudentRepository.save(ExamRoomStudent.builder()
                            .examSessionId(sessionId)
                            .examScheduleId(scheduleId)
                            .mssv(candidate.getMssv())
                            .fullName(candidate.getFullName())
                            .classGroup(candidate.getClassGroup())
                            .seatNumber(candidate.getSeatNumber())
                            .sbdCode(candidate.getSbd())
                            .build());
                }
            }
        }
        if (writeSession != null) {
            // Dirty checking and the scoped JDBC batch persist the final registration
            // rows before any mirror insert. All writes are on the same ORM connection
            // and rollback with the caller; neither commit nor autocommit is changed.
            studentRegistrationRepository.flush();
            insertRoomSnapshots(writeSession, sessionId, scheduleId, result);
        }
    }

    private boolean roomMoveReusesExistingSbd(Session writeSession, Long sessionId,
                                               List<SeatingCandidateDTO> rows) {
        return writeSession.doReturningWork(connection -> {
            if (connection.getAutoCommit()) {
                throw new java.sql.SQLException("Seating overlap check requires the current transaction");
            }
            String sql = "SELECT id FROM student_registrations WHERE exam_session_id = ? AND sbd IN ("
                    + String.join(",", Collections.nCopies(rows.size(), "?")) + ") LIMIT 1 FOR UPDATE";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setLong(1, sessionId);
                for (int i = 0; i < rows.size(); i++) {
                    statement.setString(i + 2, rows.get(i).getSbd());
                }
                try (var found = statement.executeQuery()) {
                    return found.next();
                }
            }
        });
    }

    private void deletePriorRoomSnapshots(Session writeSession, Long sessionId) {
        writeSession.doWork(connection -> {
            if (connection.getAutoCommit()) {
                throw new java.sql.SQLException("Seating delete requires the current transaction");
            }
            try (PreparedStatement statement = connection.prepareStatement(
                    "DELETE FROM exam_room_students WHERE exam_session_id = ?")) {
                statement.setLong(1, sessionId);
                statement.executeUpdate();
            }
        });
    }

    private void insertRoomSnapshots(Session writeSession, Long sessionId, Long scheduleId,
                                     List<SeatingCandidateDTO> rows) {
        // IDs are database-generated; inserting these fresh mirror rows together
        // avoids the per-entity IDENTITY inserts. Do not bypass the parent/session
        // lock, claim checks, or unique constraints above.
        final int chunkSize = 100;
        writeSession.doWork(connection -> {
            if (connection.getAutoCommit()) {
                throw new java.sql.SQLException("Seating write requires the current transaction");
            }
            for (int from = 0; from < rows.size(); from += chunkSize) {
                int to = Math.min(from + chunkSize, rows.size());
                String sql = "INSERT INTO exam_room_students "
                        + "(exam_session_id,exam_schedule_id,mssv,full_name,class_group,seat_number,sbd_code,created_at) VALUES "
                        + String.join(",", Collections.nCopies(to - from, "(?,?,?,?,?,?,?,?)"));
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    int parameter = 1;
                    for (int i = from; i < to; i++) {
                        SeatingCandidateDTO row = rows.get(i);
                        statement.setLong(parameter++, sessionId);
                        if (scheduleId == null) {
                            statement.setNull(parameter++, Types.BIGINT);
                        } else {
                            statement.setLong(parameter++, scheduleId);
                        }
                        statement.setString(parameter++, row.getMssv());
                        statement.setString(parameter++, row.getFullName());
                        statement.setString(parameter++, row.getClassGroup());
                        statement.setInt(parameter++, row.getSeatNumber());
                        statement.setString(parameter++, row.getSbd());
                        // Matches ExamRoomStudent's pre-persist timestamp.
                        statement.setTimestamp(parameter++, Timestamp.valueOf(LocalDateTime.now()));
                    }
                    if (statement.executeUpdate() != to - from) {
                        throw new java.sql.SQLException("Incomplete seating snapshot insert");
                    }
                }
            }
        });
    }

    private boolean matchesExistingSeating(Long sessionId, Long scheduleId,
                                            List<StudentRegistration> registrations,
                                            List<SeatingCandidateDTO> expected) {
        for (int i = 0; i < registrations.size(); i++) {
            StudentRegistration reg = registrations.get(i);
            SeatingCandidateDTO candidate = expected.get(i);
            if (!Objects.equals(reg.getSeatNumber(), candidate.getSeatNumber())
                    || !Objects.equals(reg.getSbd(), candidate.getSbd())) {
                return false;
            }
        }
        if (examRoomStudentRepository == null || sessionId == null) {
            return true;
        }
        List<ExamRoomStudent> existing = examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(sessionId);
        if (existing.size() != expected.size()) {
            return false;
        }
        for (int i = 0; i < existing.size(); i++) {
            ExamRoomStudent row = existing.get(i);
            SeatingCandidateDTO candidate = expected.get(i);
            if (!Objects.equals(row.getExamScheduleId(), scheduleId)
                    || !Objects.equals(row.getMssv(), candidate.getMssv())
                    || row.getSeatNumber() != candidate.getSeatNumber()
                    || !Objects.equals(row.getSbdCode(), candidate.getSbd())
                    || !Objects.equals(row.getFullName(), candidate.getFullName())
                    || !Objects.equals(row.getClassGroup(), candidate.getClassGroup())) {
                return false;
            }
        }
        return true;
    }

    @Transactional(rollbackFor = Exception.class)
    public void ensureUniqueSbdsBeforeLock(Long scheduleId) {
        if (scheduleId == null || examSessionRepository == null) {
            return;
        }
        lockScheduleForSeating(scheduleId);
        List<ExamSession> sessions = examSessionRepository.findByExamScheduleId(scheduleId).stream()
                .sorted(Comparator
                        .comparing(ExamSession::getExamDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingInt(ExamSession::getTimeSlot)
                        .thenComparing(ExamSession::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        sessions.forEach(this::requireCampusSeating);
        // Pass 1: reserve every valid existing SBD across the whole schedule before assigning blanks/duplicates
        Set<String> claimedSbdsAcrossSchedule = new HashSet<>();
        record SessionSbdPlan(ExamSession session, List<StudentRegistration> sorted, List<StudentRegistration> needsAssignment) {}
        List<SessionSbdPlan> plans = new ArrayList<>();

        for (ExamSession session : sessions) {
            if (session.getRoom() == null || session.getRegistrations() == null || session.getRegistrations().isEmpty()) {
                continue;
            }
            List<StudentRegistration> sorted = sortVietnameseAZ(session.getRegistrations());
            List<StudentRegistration> needsAssignment = new ArrayList<>();
            for (StudentRegistration reg : sorted) {
                String existing = reg.getSbd() != null ? reg.getSbd().trim() : "";
                if (existing.isEmpty()
                        || isTemporaryDuplicatePlaceholder(existing)
                        || hasStaleRoomPrefix(session, existing)
                        || !claimedSbdsAcrossSchedule.add(existing.toUpperCase(Locale.ROOT))) {
                    needsAssignment.add(reg);
                }
            }
            plans.add(new SessionSbdPlan(session, sorted, needsAssignment));
        }

        // Pass 2: compute target SBDs & missing seats in memory before flushing to avoid unique-key swap collisions
        Map<StudentRegistration, String> targetSbdByReg = new LinkedHashMap<>();
        Set<String> oldSbdsBeingReplaced = new HashSet<>();
        Set<String> newTargetSbdsUpper = new HashSet<>();
        Map<Long, List<StudentRegistration>> updatedRegsBySession = new LinkedHashMap<>();
        for (SessionSbdPlan plan : plans) {
            ExamSession session = plan.session();
            List<StudentRegistration> sorted = plan.sorted();
            List<StudentRegistration> needsAssignment = plan.needsAssignment();
            Set<StudentRegistration> sessionUpdated = new LinkedHashSet<>(needsAssignment);

            if (!needsAssignment.isEmpty()) {
                String academicTerm = session.getExamSchedule() != null ? session.getExamSchedule().getAcademicTerm() : null;
                String roomCode = session.getRoom().getRoomCode();
                int seq = 1;
                for (StudentRegistration reg : needsAssignment) {
                    if (reg.getSbd() != null && !reg.getSbd().isBlank()) {
                        oldSbdsBeingReplaced.add(reg.getSbd().trim().toUpperCase(Locale.ROOT));
                    }
                    String candidate;
                    do {
                        candidate = formatStandardSbd(academicTerm, roomCode, seq++);
                    } while (!claimedSbdsAcrossSchedule.add(candidate.toUpperCase(Locale.ROOT)));
                    targetSbdByReg.put(reg, candidate);
                    newTargetSbdsUpper.add(candidate.toUpperCase(Locale.ROOT));
                }
            }

            Set<Integer> usedSeats = collectOccupiedSeats(sorted);
            int nextFreeSeat = 1;
            for (StudentRegistration reg : sorted) {
                if (reg.getSeatNumber() == null || reg.getSeatNumber() <= 0) {
                    while (!usedSeats.add(nextFreeSeat)) {
                        nextFreeSeat++;
                    }
                    reg.setSeatNumber(nextFreeSeat++);
                    sessionUpdated.add(reg);
                }
            }
            if (!sessionUpdated.isEmpty()) {
                updatedRegsBySession.put(session.getId(), new ArrayList<>(sessionUpdated));
            }
        }

        if (studentRegistrationRepository != null && !Collections.disjoint(oldSbdsBeingReplaced, newTargetSbdsUpper)) {
            List<StudentRegistration> toClear = new ArrayList<>();
            for (StudentRegistration reg : targetSbdByReg.keySet()) {
                if (reg.getSbd() != null && !reg.getSbd().isBlank()) {
                    reg.setSbd(null);
                    toClear.add(reg);
                }
            }
            if (!toClear.isEmpty()) {
                studentRegistrationRepository.saveAll(toClear);
                studentRegistrationRepository.flush();
            }
        }

        for (Map.Entry<StudentRegistration, String> entry : targetSbdByReg.entrySet()) {
            entry.getKey().setSbd(entry.getValue());
        }

        boolean anyRegistrationUpdated = false;
        for (List<StudentRegistration> updatedRegs : updatedRegsBySession.values()) {
            if (studentRegistrationRepository != null) {
                studentRegistrationRepository.saveAll(updatedRegs);
            }
            anyRegistrationUpdated = true;
        }
        if (anyRegistrationUpdated && studentRegistrationRepository != null) {
            studentRegistrationRepository.flush();
        }

        Map<Long, List<StudentRegistration>> sessionsToSync = new LinkedHashMap<>();
        for (SessionSbdPlan plan : plans) {
            ExamSession session = plan.session();
            List<StudentRegistration> sorted = plan.sorted();
            boolean sessionChanged = updatedRegsBySession.containsKey(session.getId());
            if (examRoomStudentRepository != null && session.getId() != null) {
                List<ExamRoomStudent> existingRoomStudents =
                        examRoomStudentRepository.findByExamSessionIdOrderBySeatNumberAsc(session.getId());
                Map<String, ExamRoomStudent> existingByMssv = new HashMap<>();
                for (ExamRoomStudent ers : existingRoomStudents) {
                    if (ers.getMssv() != null) {
                        existingByMssv.put(ers.getMssv().trim().toUpperCase(Locale.ROOT), ers);
                    }
                }
                boolean needsSync = sessionChanged
                        || existingRoomStudents.size() != sorted.size()
                        || existingRoomStudents.stream().anyMatch(ers -> !Objects.equals(scheduleId, ers.getExamScheduleId()))
                        || sorted.stream().anyMatch(reg -> {
                            if (reg.getMssv() == null) {
                                return true;
                            }
                            ExamRoomStudent ers = existingByMssv.get(reg.getMssv().trim().toUpperCase(Locale.ROOT));
                            return ers == null
                                    || !Objects.equals(reg.getSbd(), ers.getSbdCode())
                                    || !Objects.equals(reg.getSeatNumber(), ers.getSeatNumber());
                        });
                if (needsSync) {
                    sessionsToSync.put(session.getId(), sorted);
                }
            }
        }
        if (examRoomStudentRepository != null && !sessionsToSync.isEmpty()) {
            for (Long syncSessionId : sessionsToSync.keySet()) {
                examRoomStudentRepository.deleteByExamSessionId(syncSessionId);
            }
            examRoomStudentRepository.flush();
            for (Map.Entry<Long, List<StudentRegistration>> entry : sessionsToSync.entrySet()) {
                int fallbackSeat = 1;
                for (StudentRegistration reg : entry.getValue()) {
                    int seatNum = reg.getSeatNumber() != null && reg.getSeatNumber() > 0
                            ? reg.getSeatNumber()
                            : fallbackSeat;
                    examRoomStudentRepository.save(ExamRoomStudent.builder()
                            .examSessionId(entry.getKey())
                            .examScheduleId(scheduleId)
                            .mssv(reg.getMssv())
                            .fullName(reg.getFullName())
                            .classGroup(reg.getClassGroup() != null ? reg.getClassGroup() : "N/A")
                            .seatNumber(seatNum)
                            .sbdCode(reg.getSbd())
                            .build());
                    fallbackSeat++;
                }
            }
            examRoomStudentRepository.flush();
        }
        if (anyRegistrationUpdated || !sessionsToSync.isEmpty()) {
            invalidateStudentScheduleCache();
        }
    }

    private boolean isTemporaryDuplicatePlaceholder(String sbd) {
        return sbd != null && sbd.toUpperCase(Locale.ROOT).matches(".*_DUP_\\d+$");
    }

    private boolean hasStaleRoomPrefix(ExamSession session, String existingSbd) {
        if (session == null || session.getRoom() == null || existingSbd == null || existingSbd.isBlank()) {
            return false;
        }
        String expectedPrefix = buildSbdPrefix(session, session.getRoom().getRoomCode()).toUpperCase(Locale.ROOT);
        String upper = existingSbd.trim().toUpperCase(Locale.ROOT);
        if (upper.startsWith(expectedPrefix + "_") || upper.startsWith(expectedPrefix + "-")) {
            return false;
        }
        String academicTerm = session.getExamSchedule() != null ? session.getExamSchedule().getAcademicTerm() : null;
        String termCode = normalizeTermCode(academicTerm);
        return !termCode.isEmpty()
                && upper.matches("^" + java.util.regex.Pattern.quote(termCode) + "_[A-Z0-9]+_\\d{3}$");
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public byte[] exportRollCallPDF(Long sessionId) {
        return rollCallDocumentBuilder.buildPdf(prepareSessionWithStableSbd(sessionId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public byte[] exportRollCallExcel(Long sessionId) {
        return rollCallDocumentBuilder.buildExcel(prepareSessionWithStableSbd(sessionId));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public byte[] exportRoomAttendancePDF(Long scheduleId, Long roomId) {
        return exportRoomAttendancePDF(scheduleId, roomId, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public byte[] exportRoomAttendancePDF(Long scheduleId, Long roomId, Long sessionId) {
        List<RollCallDocumentBuilder.RollCallDocumentData> sessions =
                prepareSessionsForScheduleRoom(scheduleId, roomId, sessionId);
        return rollCallDocumentBuilder.buildPdf(sessions);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public byte[] exportRoomAttendanceExcel(Long scheduleId, Long roomId) {
        return exportRoomAttendanceExcel(scheduleId, roomId, null);
    }

    @Transactional(isolation = Isolation.READ_COMMITTED, rollbackFor = Exception.class)
    public byte[] exportRoomAttendanceExcel(Long scheduleId, Long roomId, Long sessionId) {
        List<RollCallDocumentBuilder.RollCallDocumentData> sessions =
                prepareSessionsForScheduleRoom(scheduleId, roomId, sessionId);
        return rollCallDocumentBuilder.buildExcel(sessions);
    }

    private ExamSession findSessionOrThrow(Long sessionId) {
        return examSessionRepository.findById(sessionId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy ca thi với mã: " + sessionId));
    }

    private RollCallDocumentBuilder.RollCallDocumentData prepareSessionWithStableSbd(Long sessionId) {
        // The scalar lookup only selects the lock owner; load the entity and seats after locking.
        Optional<Long> parentId = examSessionRepository.findScheduleIdBySessionId(sessionId);
        Optional<ScheduleLockState> state = parentId.flatMap(this::lockScheduleAndReadFreshState);
        ExamSession session = findSessionOrThrow(sessionId);
        Long scheduleId = session.getExamSchedule() == null ? null : session.getExamSchedule().getId();
        if (!Objects.equals(parentId.orElse(null), scheduleId)) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Ca thi đã đổi lịch trong khi xuất điểm danh. Vui lòng tải lại.");
        }
        int assigned = ensureStableSbdPersisted(session, state);
        recordExportSbdAssignment(scheduleId, session.getRoom() == null ? null : session.getRoom().getId(),
                sessionId, assigned);
        Map<Integer, ExamSlotConfig> slotConfigs =
                ExamSlotTimeResolver.resolveSlotConfigs(examTimeframeConfigRepository, session.getExamSchedule());
        return rollCallDocumentBuilder.prepareData(session, slotConfigs, !historicalReadOnly(session));
    }

    private List<RollCallDocumentBuilder.RollCallDocumentData> prepareSessionsForScheduleRoom(
            Long scheduleId,
            Long roomId,
            Long sessionId
    ) {
        Optional<ScheduleLockState> state = lockScheduleAndReadFreshState(scheduleId);
        List<ExamSession> matching = examSessionRepository.findByExamScheduleId(scheduleId).stream()
                .filter(s -> s.getRoom() != null && Objects.equals(s.getRoom().getId(), roomId))
                .filter(s -> sessionId == null || Objects.equals(s.getId(), sessionId))
                .sorted(Comparator
                        .comparing(ExamSession::getExamDate, Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparingInt(ExamSession::getTimeSlot)
                        .thenComparing(ExamSession::getId, Comparator.nullsLast(Comparator.naturalOrder())))
                .toList();

        if (matching.isEmpty()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST.value(),
                    "Phòng thi chưa được phân công ca thi nào trong phương án lịch thi #" + scheduleId + ".");
        }

        List<ExamSession> nonEmpty = matching.stream()
                .filter(s -> s.getRegistrations() != null && !s.getRegistrations().isEmpty())
                .toList();

        if (nonEmpty.isEmpty()) {
            rollCallDocumentBuilder.prepareData(matching.get(0));
        }

        ExamSchedule schedule = nonEmpty.get(0).getExamSchedule();
        Map<Integer, ExamSlotConfig> slotConfigs =
                ExamSlotTimeResolver.resolveSlotConfigs(examTimeframeConfigRepository, schedule);

        List<RollCallDocumentBuilder.RollCallDocumentData> prepared = new ArrayList<>(nonEmpty.size());
        int assigned = 0;
        for (ExamSession session : nonEmpty) {
            assigned += ensureStableSbdPersisted(session, state);
            prepared.add(rollCallDocumentBuilder.prepareData(session, slotConfigs, !historicalReadOnly(session)));
        }
        recordExportSbdAssignment(scheduleId, roomId, sessionId, assigned);
        return prepared;
    }

    private void recordExportSbdAssignment(Long scheduleId, Long roomId, Long sessionId, int assigned) {
        if (assigned == 0) {
            return;
        }
        if (roomSeatingAuditWriter != null) {
            roomSeatingAuditWriter.record("ASSIGN_EXPORT_SBD", "ExamSchedule#" + scheduleId, null,
                    "{\"roomId\":" + roomId + ",\"sessionId\":" + sessionId + ",\"assignedCount\":" + assigned + "}");
        }
        invalidateStudentScheduleCache();
    }

    private int ensureStableSbdPersisted(ExamSession session, Optional<ScheduleLockState> state) {
        if (session == null || session.getRoom() == null
                || session.getRoom().getRoomCode() == null || session.getRoom().getRoomCode().isBlank()
                || historicalReadOnly(session)) {
            return 0;
        }
        boolean nonEditable = state
                .map(st -> isScheduleNonEditable(st.status(), st.locked()))
                .orElseGet(() -> session.getExamSchedule() != null
                        && isScheduleNonEditable(session.getExamSchedule().getStatus(), session.getExamSchedule().isLocked()));
        if (nonEditable) {
            return 0;
        }
        List<StudentRegistration> regs = session.getRegistrations();
        if (regs == null || regs.isEmpty()) {
            return 0;
        }

        List<StudentRegistration> uniqueRegs = rollCallDocumentBuilder.deduplicateByMssv(regs);
        Set<String> usedSbds = new HashSet<>();
        int maxSeat = 0;
        List<StudentRegistration> missingSbd = new ArrayList<>();
        for (StudentRegistration reg : uniqueRegs) {
            if (reg == null) {
                continue;
            }
            if (reg.getSeatNumber() != null && reg.getSeatNumber() > maxSeat) {
                maxSeat = reg.getSeatNumber();
            }
            if (reg.getSbd() != null && !reg.getSbd().isBlank()) {
                usedSbds.add(reg.getSbd().trim().toUpperCase(Locale.ROOT));
            } else {
                missingSbd.add(reg);
            }
        }

        if (missingSbd.isEmpty()) {
            return 0;
        }

        Long scheduleId = session.getExamSchedule() != null ? session.getExamSchedule().getId() : null;
        if (scheduleId == null || state.isEmpty()) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể xác nhận khóa lịch thi để cấp số báo danh. Vui lòng tải lại.");
        }
        Room room = session.getRoom();
        String academicTerm = session.getExamSchedule().getAcademicTerm();
        usedSbds.addAll(collectClaimedSbdsInOtherSessions(session));

        List<StudentRegistration> sortedMissing = rollCallDocumentBuilder.sortVietnameseAZ(missingSbd);
        int nextSeq = 1;
        for (StudentRegistration reg : sortedMissing) {
            String candidate;
            do {
                candidate = formatStandardSbd(academicTerm, room.getRoomCode(), nextSeq++);
            } while (!usedSbds.add(candidate.toUpperCase(Locale.ROOT)));
            reg.setSbd(candidate);
            if (reg.getSeatNumber() == null || reg.getSeatNumber() <= 0) {
                reg.setSeatNumber(++maxSeat);
            }
        }

        if (studentRegistrationRepository != null) {
            studentRegistrationRepository.saveAll(sortedMissing);
            return sortedMissing.size();
        }
        return 0;
    }
}
