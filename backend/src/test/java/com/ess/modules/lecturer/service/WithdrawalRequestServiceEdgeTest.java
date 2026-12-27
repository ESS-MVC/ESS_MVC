package com.ess.modules.lecturer.service;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.IncomingSwapRequestDTO;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.lecturer.entity.LecturerBusyTime;
import com.ess.modules.lecturer.entity.WithdrawRequest;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.entity.ExamSchedule;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.schedule.repository.ExamSessionRepository;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.ess.modules.constraint.entity.ExamSlotConfig;
import com.ess.modules.constraint.entity.ExamTimeframeConfig;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class WithdrawalRequestServiceEdgeTest {

    @Mock private InvigilatorRepository invigilatorRepository;
    @Mock private ExamSessionRepository examSessionRepository;
    @Mock private WithdrawRequestRepository withdrawRequestRepository;
    @Mock private LecturerBusyTimeRepository lecturerBusyTimeRepository;
    @Mock private ExamTimeframeConfigRepository examTimeframeConfigRepository;
    @Mock private FacultyNameResolver facultyNameResolver;

    private WithdrawalRequestService service;

    @BeforeEach
    void setUp() {
        service = WithdrawalServiceTestFixture.requestService(
                invigilatorRepository,
                examSessionRepository,
                withdrawRequestRepository,
                lecturerBusyTimeRepository,
                examTimeframeConfigRepository,
                facultyNameResolver);
    }

    private Invigilator inv(Long id, String code, String name, Long facultyId, Long departmentId, int max) {
        return Invigilator.builder()
                .id(id).teacherCode(code).fullName(name).facultyId(facultyId).departmentId(departmentId)
                .maxDutySlots(max).isActive(true).build();
    }

    private ExamSession session(Long id, LocalDate date, int slot, Invigilator... invigilators) {
        return ExamSession.builder()
                .id(id).examDate(date).timeSlot(slot).durationMinutes(90)
                .examSchedule(ExamSchedule.builder().id(7L).academicTerm("HK1").status("PUBLISHED").build())
                .subject(Subject.builder().id(1L).subjectCode("IT202").responsibleDepartmentId(10L).subjectName("Hệ điều hành")
                        .faculty("CNTT").examFormat(invigilators.length == 1 ? "MULTIPLE_CHOICE" : "ESSAY").isGeneral(false).build())
                .invigilators(new java.util.ArrayList<>(List.of(invigilators)))
                .build();
    }

    @Test
    @DisplayName("ESS-56: getMyRequests trả rỗng cho mã GV không tồn tại hoặc chưa có đơn")
    void getMyRequests_UnknownTeacherOrNoRequests_ReturnsEmpty() {
        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertTrue(service.getMyRequests("GV404").isEmpty());

        Invigilator gv = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(withdrawRequestRepository.findByTeacherIdOrderByCreatedAtDesc(1L)).thenReturn(List.of());
        assertTrue(service.getMyRequests("GV001").isEmpty());
    }

    @Test
    @DisplayName("ESS-56: getMyRequests ánh xạ đầy đủ thông tin GV thay thế, người gửi và trạng thái")
    void getMyRequests_WithSubstituteAndSession_MapsFullDto() {
        Invigilator gv = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        Invigilator peer = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, gv);
        WithdrawRequest req = WithdrawRequest.builder()
                .id(50L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L)
                .reason("Đổi ca").status("PENDING_PEER")
                .peerConfirmedAt(LocalDateTime.of(2026, 12, 23, 8, 0))
                .createdAt(LocalDateTime.of(2026, 12, 22, 8, 0))
                .build();
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(withdrawRequestRepository.findByTeacherIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(req));
        when(examSessionRepository.findAllById(List.of(88L))).thenReturn(List.of(examSession));
        when(invigilatorRepository.findAllById(List.of(2L))).thenReturn(List.of(peer));

        List<MyWithdrawalRequestDTO> result = service.getMyRequests("GV001");

        assertEquals(1, result.size());
        MyWithdrawalRequestDTO dto = result.get(0);
        assertEquals(50L, dto.getId());
        assertEquals("IT202", dto.getSubjectCode());
        assertEquals("Hệ điều hành", dto.getSubjectName());
        assertEquals("2026-12-25", dto.getExamDate());
        assertEquals(1, dto.getTimeSlot());
        assertEquals("PENDING_PEER", dto.getStatus());
        assertEquals("Chờ GV xác nhận", dto.getStatusLabel());
        assertEquals("ThS. B", dto.getSubstituteName());
        assertEquals("GV002", dto.getSubstituteCode());
        assertEquals("TS. A", dto.getRequesterName());
        assertEquals("GV001", dto.getRequesterCode());
        assertEquals("2026-12-23T08:00", dto.getPeerConfirmedAt());
        assertEquals("2026-12-22T08:00", dto.getCreatedAt());
    }

    @Test
    @DisplayName("ESS-56: getMyRequests với ca thi không còn tồn tại vẫn trả DTO an toàn")
    void getMyRequests_MissingSessionOrSubstitute_UsesFallbackFields() {
        Invigilator gv = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        WithdrawRequest req = WithdrawRequest.builder()
                .id(51L).teacherId(1L).sessionId(999L).reason("Rút ca").status("PENDING").build();
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(withdrawRequestRepository.findByTeacherIdOrderByCreatedAtDesc(1L)).thenReturn(List.of(req));
        when(examSessionRepository.findAllById(List.of(999L))).thenReturn(List.of());

        MyWithdrawalRequestDTO dto = service.getMyRequests("GV001").get(0);

        assertEquals("Ca thi #999", dto.getSubjectName());
        assertEquals("", dto.getSubjectCode());
        assertEquals("", dto.getExamDate());
        assertEquals(0, dto.getTimeSlot());
        assertEquals("", dto.getRoomCode());
        assertNull(dto.getSubstituteName());
        assertEquals("TS. A", dto.getRequesterName());
    }

    @Test
    @DisplayName("ESS-56: cancel cho phép hủy PENDING_PEER, chặn trạng thái đã xử lý và đơn người khác")
    void cancel_AllowsPendingPeer_AndRejectsInvalidStates() {
        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.cancel("GV404", 10L));

        Invigilator gv = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        WithdrawRequest pendingPeer = WithdrawRequest.builder().id(10L).teacherId(1L).status("PENDING_PEER").build();
        WithdrawRequest draft = WithdrawRequest.builder().id(13L).teacherId(1L).status("DRAFT").build();
        WithdrawRequest approved = WithdrawRequest.builder().id(11L).teacherId(1L).status("APPROVED").build();
        when(withdrawRequestRepository.findByIdAndTeacherIdForUpdate(10L, 1L)).thenReturn(Optional.of(pendingPeer));
        when(withdrawRequestRepository.findByIdAndTeacherIdForUpdate(13L, 1L)).thenReturn(Optional.of(draft));
        when(withdrawRequestRepository.findByIdAndTeacherIdForUpdate(11L, 1L)).thenReturn(Optional.of(approved));
        when(withdrawRequestRepository.findByIdAndTeacherIdForUpdate(12L, 1L)).thenReturn(Optional.empty());
        when(withdrawRequestRepository.deleteByIdAndTeacherIdAndStatusIn(
                10L, 1L, WithdrawalRequestService.CANCELLABLE_STATUSES)).thenReturn(1);
        when(withdrawRequestRepository.deleteByIdAndTeacherIdAndStatusIn(
                13L, 1L, WithdrawalRequestService.CANCELLABLE_STATUSES)).thenReturn(1);

        assertDoesNotThrow(() -> service.cancel("GV001", 10L));
        verify(withdrawRequestRepository).deleteByIdAndTeacherIdAndStatusIn(
                10L, 1L, WithdrawalRequestService.CANCELLABLE_STATUSES);

        // Đơn nháp (chưa có minh chứng) cũng có thể hủy.
        assertDoesNotThrow(() -> service.cancel("GV001", 13L));
        verify(withdrawRequestRepository).deleteByIdAndTeacherIdAndStatusIn(
                13L, 1L, WithdrawalRequestService.CANCELLABLE_STATUSES);

        BusinessException state = assertThrows(BusinessException.class, () -> service.cancel("GV001", 11L));
        assertTrue(state.getMessage().contains("Chờ duyệt"));
        assertThrows(ResourceNotFoundException.class, () -> service.cancel("GV001", 12L));

        // Đơn vừa đổi trạng thái bởi luồng khác -> xóa có điều kiện trả 0 -> báo lỗi thay vì hủy nhầm.
        WithdrawRequest raced = WithdrawRequest.builder().id(14L).teacherId(1L).status("PENDING").build();
        when(withdrawRequestRepository.findByIdAndTeacherIdForUpdate(14L, 1L)).thenReturn(Optional.of(raced));
        when(withdrawRequestRepository.deleteByIdAndTeacherIdAndStatusIn(
                14L, 1L, WithdrawalRequestService.CANCELLABLE_STATUSES)).thenReturn(0);
        BusinessException race = assertThrows(BusinessException.class, () -> service.cancel("GV001", 14L));
        assertTrue(race.getMessage().contains("không thể hủy"));
    }

    @Test
    @DisplayName("ESS-56: getIncomingSwapRequests trả rỗng khi chưa có yêu cầu và ánh xạ người gửi khi có")
    void getIncomingSwapRequests_MapsRequesterAndPeer() {
        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertTrue(service.getIncomingSwapRequests("GV404").isEmpty());

        Invigilator peer = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findByProposedSubstituteIdAndStatusOrderByCreatedAtDesc(2L, "PENDING_PEER"))
                .thenReturn(List.of());
        assertTrue(service.getIncomingSwapRequests("GV002").isEmpty());

        Invigilator requester = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, requester);
        WithdrawRequest req = WithdrawRequest.builder()
                .id(70L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L)
                .reason("Nhờ đổi ca").status("PENDING_PEER").build();
        when(withdrawRequestRepository.findByProposedSubstituteIdAndStatusOrderByCreatedAtDesc(2L, "PENDING_PEER"))
                .thenReturn(List.of(req));
        when(examSessionRepository.findAllById(List.of(88L))).thenReturn(List.of(examSession));
        when(invigilatorRepository.findAllById(List.of(1L))).thenReturn(List.of(requester));

        List<IncomingSwapRequestDTO> incoming = service.getIncomingSwapRequests("GV002");
        assertEquals(1, incoming.size());
        assertEquals("TS. A", incoming.get(0).getRequesterName());
        assertEquals("GV001", incoming.get(0).getRequesterCode());
        assertEquals("Nhờ đổi ca", incoming.get(0).getReason());
        assertEquals("PENDING_PEER", incoming.get(0).getStatus());
        assertEquals("Chờ GV xác nhận", incoming.get(0).getStatusLabel());
    }

    @Test
    @DisplayName("ESS-56: confirmPeerSwap chặn GV không phải người được đề xuất, đơn hết hạn hoặc không tồn tại")
    void confirmPeerSwap_RejectsUnknownWrongPeerAndWrongStatus() {
        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.confirmPeerSwap("GV404", 100L));

        Invigilator peer = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findSessionIdByRequestId(404L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.confirmPeerSwap("GV002", 404L));

        WithdrawRequest otherPeer = WithdrawRequest.builder()
                .id(100L).teacherId(1L).sessionId(88L).proposedSubstituteId(99L).status("PENDING_PEER").build();
        WithdrawRequest alreadyApproved = WithdrawRequest.builder()
                .id(101L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L).status("PENDING").build();
        when(withdrawRequestRepository.findSessionIdByRequestId(100L)).thenReturn(Optional.of(88L));
        when(withdrawRequestRepository.findSessionIdByRequestId(101L)).thenReturn(Optional.of(88L));
        when(examSessionRepository.findByIdForUpdate(88L))
                .thenReturn(Optional.of(ExamSession.builder().id(88L).build()));
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(otherPeer));
        when(withdrawRequestRepository.findByIdForUpdate(101L)).thenReturn(Optional.of(alreadyApproved));

        BusinessException wrongPeer = assertThrows(BusinessException.class,
                () -> service.confirmPeerSwap("GV002", 100L));
        assertTrue(wrongPeer.getMessage().contains("không phải là giảng viên được đề xuất"));

        BusinessException wrongStatus = assertThrows(BusinessException.class,
                () -> service.confirmPeerSwap("GV002", 101L));
        assertTrue(wrongStatus.getMessage().contains("Chờ giảng viên xác nhận"));
        verify(withdrawRequestRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: confirmPeerSwap chặn ca thi đã diễn ra")
    void confirmPeerSwap_BlocksPastExam() {
        Invigilator peer = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        WithdrawRequest req = WithdrawRequest.builder()
                .id(100L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L).status("PENDING_PEER").build();
        ExamSession pastSession = session(88L, LocalDate.now().minusDays(1), 2, peer);
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findSessionIdByRequestId(100L)).thenReturn(Optional.of(88L));
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(req));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(pastSession));
        lenient().when(examSessionRepository.findById(88L)).thenReturn(Optional.of(pastSession));

        BusinessException ex = assertThrows(BusinessException.class,
                () -> service.confirmPeerSwap("GV002", 100L));
        assertTrue(ex.getMessage().contains("đã diễn ra"));
        verify(withdrawRequestRepository, never()).save(any());
    }

    @Test
    @DisplayName("ESS-56: rejectPeerSwap chặn thiếu lý do, sai người, sai trạng thái hoặc không tồn tại")
    void rejectPeerSwap_RejectsInvalidReasonPeerAndStatus() {
        BusinessException nullReason = assertThrows(BusinessException.class,
                () -> service.rejectPeerSwap("GV002", 100L, null));
        assertTrue(nullReason.getMessage().contains("lý do"));

        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.rejectPeerSwap("GV404", 100L, "Bận"));

        Invigilator peer = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findByIdForUpdate(404L)).thenReturn(Optional.empty());
        when(withdrawRequestRepository.findById(404L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class, () -> service.rejectPeerSwap("GV002", 404L, "Bận"));

        WithdrawRequest otherPeer = WithdrawRequest.builder()
                .id(100L).teacherId(1L).sessionId(88L).proposedSubstituteId(99L).status("PENDING_PEER").build();
        WithdrawRequest rejected = WithdrawRequest.builder()
                .id(101L).teacherId(1L).sessionId(88L).proposedSubstituteId(2L).status("REJECTED").build();
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(otherPeer));
        when(withdrawRequestRepository.findByIdForUpdate(101L)).thenReturn(Optional.of(rejected));

        assertTrue(assertThrows(BusinessException.class,
                () -> service.rejectPeerSwap("GV002", 100L, "Bận")).getMessage().contains("đề xuất"));
        assertTrue(assertThrows(BusinessException.class,
                () -> service.rejectPeerSwap("GV002", 101L, "Bận")).getMessage().contains("Chờ giảng viên xác nhận"));
    }

    @Test
    @DisplayName("ESS-56: gợi ý đổi ca lọc GV khác bộ môn với môn thực hành và GV đã có trong ca")
    void getSwapCandidates_PracticalSubjectRequiresSameDepartment() {
        Invigilator current = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        Invigilator sameDept = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        Invigilator otherDept = inv(3L, "GV003", "ThS. C", 1L, 20L, 8);
        Invigilator alreadyInSession = inv(4L, "GV004", "ThS. D", 1L, 10L, 8);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, current);
        examSession.getSubject().setExamFormat("PRACTICAL");
        examSession.getInvigilators().add(alreadyInSession);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(current));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(examSession));
        when(invigilatorRepository.findAll()).thenReturn(List.of(current, sameDept, otherDept, alreadyInSession));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 2L)).thenReturn(1L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 3L)).thenReturn(1L);
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of());
        when(examSessionRepository.findByInvigilatorId(3L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(2L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(3L)).thenReturn(List.of());
        when(facultyNameResolver.resolve(1L)).thenReturn("Công nghệ Thông tin");

        List<EligibleReplacementOptionDTO> result = service.getSwapCandidates("GV001", 88L);
        assertEquals(1, result.size());
        assertEquals(2L, result.get(0).getId());
    }

    @Test
    @DisplayName("ESS-56: gợi ý đổi ca loại trừ trùng ca với lịch LOCKED/ADJUSTED (HC-05)")
    void getSwapCandidates_ExcludesLockedAndAdjustedOverlaps() {
        Invigilator current = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        Invigilator lockedCandidate = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        Invigilator adjustedCandidate = inv(3L, "GV003", "ThS. C", 1L, 10L, 8);
        Invigilator freeCandidate = inv(4L, "GV004", "ThS. D", 1L, 10L, 8);
        ExamSession target = session(88L, LocalDate.of(2026, 12, 25), 1, current);

        ExamSession lockedSession = session(89L, LocalDate.of(2026, 12, 25), 1, lockedCandidate);
        lockedSession.setExamSchedule(ExamSchedule.builder().id(8L).status("LOCKED").build());
        ExamSession adjustedSession = session(90L, LocalDate.of(2026, 12, 25), 1, adjustedCandidate);
        adjustedSession.setExamSchedule(ExamSchedule.builder().id(9L).status("ADJUSTED").build());

        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(current));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(target));
        when(invigilatorRepository.findAll()).thenReturn(List.of(current, lockedCandidate, adjustedCandidate, freeCandidate));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 2L)).thenReturn(0L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 3L)).thenReturn(0L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 4L)).thenReturn(0L);
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of(lockedSession));
        when(examSessionRepository.findByInvigilatorId(3L)).thenReturn(List.of(adjustedSession));
        when(examSessionRepository.findByInvigilatorId(4L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(4L)).thenReturn(List.of());
        when(facultyNameResolver.resolve(1L)).thenReturn("Công nghệ Thông tin");

        List<EligibleReplacementOptionDTO> result = service.getSwapCandidates("GV001", 88L);
        assertEquals(1, result.size());
        assertEquals(4L, result.get(0).getId());
    }

    @Test
    @DisplayName("ESS-56: gợi ý đổi ca cho môn đại cương cho phép khác khoa và dùng định mức toàn cục khi chưa có lịch")
    void getSwapCandidates_GeneralSubjectAllowsOtherFaculty_AndGlobalDutyCount() {
        Invigilator current = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        Invigilator otherFaculty = inv(2L, "GV002", "ThS. B", 2L, 20L, 8);
        ExamSession examSession = session(88L, null, 1, current);
        examSession.setExamSchedule(null);
        examSession.getSubject().setGeneral(true);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(current));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(examSession));
        when(invigilatorRepository.findAll()).thenReturn(List.of(current, otherFaculty));
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(3L);
        when(facultyNameResolver.resolve(2L)).thenReturn("Toán & Thống kê");

        List<EligibleReplacementOptionDTO> result = service.getSwapCandidates("GV001", 88L);
        assertEquals(1, result.size());
        assertEquals("Toán & Thống kê", result.get(0).getFacultyName());
        assertEquals(3, result.get(0).getCurrentDutyCount());
    }

    @Test
    @DisplayName("ESS-56: gợi ý đổi ca với GV/ca thi không tồn tại vẫn an toàn; busy time và định mức bị chặn")
    void getSwapCandidates_UnknownContextAndBusyOrMaxedCandidates() {
        WithdrawalRequestService noFacultyService = WithdrawalServiceTestFixture.requestService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, facultyNameResolver);
        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        when(examSessionRepository.findById(999L)).thenReturn(Optional.empty());
        Invigilator active = inv(2L, "GV002", "ThS. B", 2L, 20L, 8);
        when(invigilatorRepository.findAll()).thenReturn(List.of(active));
        when(examSessionRepository.countByInvigilatorId(2L)).thenReturn(1L);

        List<EligibleReplacementOptionDTO> all = noFacultyService.getSwapCandidates("GV404", 999L);
        assertEquals(1, all.size());
        assertNull(all.get(0).getFacultyName());

        Invigilator current = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        Invigilator busy = inv(3L, "GV003", "ThS. C", 1L, 10L, 8);
        Invigilator maxed = inv(4L, "GV004", "ThS. D", 1L, 10L, 2);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, current);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(current));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(examSession));
        when(invigilatorRepository.findAll()).thenReturn(List.of(current, busy, maxed));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 3L)).thenReturn(1L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 4L)).thenReturn(2L);
        when(examSessionRepository.findByInvigilatorId(3L)).thenReturn(List.of());
        when(lecturerBusyTimeRepository.findByTeacherIdOrderByBusyDateAscBusySlotAsc(3L))
                .thenReturn(List.of(LecturerBusyTime.builder().id(1L).teacherId(3L)
                        .busyDate(LocalDate.of(2026, 12, 25)).busySlot(1).build()));

        assertTrue(service.getSwapCandidates("GV001", 88L).isEmpty());
    }

    @Test
    @DisplayName("ESS-56: submit chặn lý do null, GV không tồn tại và ca thi không tồn tại")
    void submit_InvalidInputs_Throw() {
        BusinessException nullReason = assertThrows(BusinessException.class,
                () -> service.submit("GV001", 88L, null, null, null));
        assertTrue(nullReason.getMessage().contains("Lý do"));

        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class,
                () -> service.submit("GV404", 88L, "Bận", null, null));

        Invigilator gv = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(999L)).thenReturn(Optional.empty());
        assertThrows(ResourceNotFoundException.class,
                () -> service.submit("GV001", 999L, "Bận", null, null));
    }

    private ExamTimeframeConfig configForSlot(int slot, LocalTime start) {
        ExamSlotConfig slotConfig = ExamSlotConfig.builder()
                .slotNumber(slot).label("Ca " + slot).startTime(start).durationMinutes(90).build();
        return ExamTimeframeConfig.builder()
                .id(1L).startDate(LocalDate.of(2026, 12, 1)).endDate(LocalDate.of(2026, 12, 31))
                .slots(new ArrayList<>(List.of(slotConfig))).build();
    }

    @Test
    @DisplayName("ESS-56: submit với đề xuất để trống tạo PENDING và lưu minh chứng PNG hợp lệ")
    void submit_BlankSuggestionAndValidPngEvidence_CreatesPendingWithStoredFile(@TempDir Path tempDir) {
        service.setUploadDir(tempDir.toString());
        service.setClock(Clock.fixed(
                LocalDateTime.of(2026, 12, 20, 7, 0).atZone(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()));
        Invigilator gv = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, gv);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(examSession));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(configForSlot(1, LocalTime.of(7, 0))));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(eq(1L), eq(88L), anyList()))
                .thenReturn(false);
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> {
            WithdrawRequest req = inv.getArgument(0);
            req.setId(200L);
            return req;
        });
        byte[] png = new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01};
        MockMultipartFile evidence = new MockMultipartFile("evidence", "minh-chung.png", "image/png", png);

        MyWithdrawalRequestDTO created = service.submit("GV001", 88L, "Bận việc", "   ", evidence);

        assertEquals("PENDING", created.getStatus());
        assertNull(created.getSubstituteName());
        assertTrue(created.getRoomCode() != null);
        verify(withdrawRequestRepository).save(argThat(req ->
                req.getEvidencePath() != null && req.getEvidencePath().startsWith("withdrawals/")
                        && req.getProposedSubstituteId() == null));
        try (var files = Files.list(tempDir.resolve("withdrawals"))) {
            assertTrue(files.anyMatch(f -> f.toString().endsWith(".png")));
        } catch (IOException e) {
            fail(e);
        }
    }

    @Test
    @DisplayName("ESS-56: minh chứng JPG/JPEG hợp lệ được lưu; nội dung giả, thiếu đuôi và lỗi đọc bị chặn")
    void submit_EvidenceMagicBytesAndReadErrors_AreValidated(@TempDir Path tempDir) {
        service.setUploadDir(tempDir.toString());
        service.setClock(Clock.fixed(
                LocalDateTime.of(2026, 12, 20, 7, 0).atZone(ZoneId.systemDefault()).toInstant(),
                ZoneId.systemDefault()));
        Invigilator gv = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, gv);
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(gv));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(examSession));
        when(examTimeframeConfigRepository.findAll()).thenReturn(List.of(configForSlot(1, LocalTime.of(7, 0))));
        when(withdrawRequestRepository.existsByTeacherIdAndSessionIdAndStatusIn(eq(1L), eq(88L), anyList()))
                .thenReturn(false);
        when(withdrawRequestRepository.save(any(WithdrawRequest.class))).thenAnswer(inv -> {
            WithdrawRequest req = inv.getArgument(0);
            req.setId(201L);
            return req;
        });

        byte[] jpg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0};
        assertEquals("PENDING", service.submit("GV001", 88L, "Lý do", null,
                new MockMultipartFile("evidence", "anh.jpg", "image/jpeg", jpg)).getStatus());
        assertEquals("PENDING", service.submit("GV001", 88L, "Lý do", null,
                new MockMultipartFile("evidence", "anh.JPEG", "image/jpeg", jpg)).getStatus());

        MockMultipartFile fakePng = new MockMultipartFile(
                "evidence", "fake.png", "image/png", "NOT_A_PNG_CONTENT".getBytes());
        assertTrue(assertThrows(BusinessException.class,
                () -> service.submit("GV001", 88L, "Lý do", null, fakePng)).getMessage().contains("MIME"));

        MockMultipartFile fakeJpg = new MockMultipartFile(
                "evidence", "fake.jpg", "image/jpeg", "12345678".getBytes());
        assertThrows(BusinessException.class,
                () -> service.submit("GV001", 88L, "Lý do", null, fakeJpg));

        MockMultipartFile noExtension = new MockMultipartFile(
                "evidence", "evidence", "application/pdf", "%PDF-1.4".getBytes());
        assertThrows(BusinessException.class,
                () -> service.submit("GV001", 88L, "Lý do", null, noExtension));

        MockMultipartFile nullFilename = new MockMultipartFile(
                "evidence", null, "application/pdf", "%PDF-1.4".getBytes());
        assertThrows(BusinessException.class,
                () -> service.submit("GV001", 88L, "Lý do", null, nullFilename));

        MockMultipartFile ioFailure = new MockMultipartFile(
                "evidence", "x.pdf", "application/pdf", "%PDF-1.4".getBytes()) {
            @Override
            public byte[] getBytes() throws IOException {
                throw new IOException("disk error");
            }
        };
        assertTrue(assertThrows(BusinessException.class,
                () -> service.submit("GV001", 88L, "Lý do", null, ioFailure))
                .getMessage().contains("Không thể đọc"));
    }

    @Test
    @DisplayName("ESS-56: getIncomingSwapRequests khi ca thi không tồn tại vẫn ánh xạ an toàn với giá trị mặc định")
    void getIncomingSwapRequests_MissingRequesterAndSession_UsesFallback() {
        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        assertTrue(service.getIncomingSwapRequests("GV404").isEmpty());

        Invigilator peer = inv(2L, "GV002", "ThS. B", 1L, 10L, 8);
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        WithdrawRequest req = WithdrawRequest.builder()
                .id(71L).teacherId(1L).sessionId(999L).proposedSubstituteId(2L)
                .reason("Nhờ đổi ca").status("PENDING").build();
        when(withdrawRequestRepository.findByProposedSubstituteIdAndStatusOrderByCreatedAtDesc(2L, "PENDING_PEER"))
                .thenReturn(List.of(req));
        when(examSessionRepository.findAllById(List.of(999L))).thenReturn(List.of());
        when(invigilatorRepository.findAllById(List.of(1L))).thenReturn(List.of());

        List<IncomingSwapRequestDTO> incoming = service.getIncomingSwapRequests("GV002");
        assertEquals(1, incoming.size());
        IncomingSwapRequestDTO dto = incoming.get(0);
        assertNull(dto.getRequesterName());
        assertEquals("Ca thi #999", dto.getSubjectName());
        assertEquals("Chờ Khảo thí duyệt", dto.getStatusLabel());
    }

    @Test
    @DisplayName("ESS-56: lọc ứng viên theo tên môn thực hành/vấn đáp và xử lý danh sách lịch thi null")
    void getSwapCandidates_PracticalSubjectByName_AndNullExistingSessions() {
        Invigilator current = inv(1L, "GV001", "TS. A", 1L, 10L, 8);
        Invigilator wrongDept = inv(2L, "GV002", "ThS. B", 1L, 20L, 8);
        Invigilator sameDeptNoExamDept = inv(3L, "GV003", "ThS. C", 1L, 10L, 8);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, current, inv(4L, "GV004", "Assigned peer", 1L, 10L, 8));
        examSession.getSubject().setExamFormat(null);
        examSession.getSubject().setSubjectName("Thực hành mạng máy tính");
        when(invigilatorRepository.findByTeacherCode("GV001")).thenReturn(Optional.of(current));
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(examSession));
        when(invigilatorRepository.findAll()).thenReturn(List.of(current, wrongDept, sameDeptNoExamDept));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 2L)).thenReturn(1L);
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 3L)).thenReturn(1L);
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(null);
        when(examSessionRepository.findByInvigilatorId(3L)).thenReturn(List.of());
        LectureStub.stubEmptyBusy(lecturerBusyTimeRepository, 2L, 3L);
        when(facultyNameResolver.resolve(1L)).thenReturn("CNTT");

        List<EligibleReplacementOptionDTO> result = service.getSwapCandidates("GV001", 88L);
        assertEquals(1, result.size());
        assertEquals(3L, result.get(0).getId());

        // Môn vấn đáp cũng lọc theo Bộ môn
        examSession.getSubject().setSubjectName("Bảo vệ vấn đáp");
        when(examSessionRepository.findByInvigilatorId(3L)).thenReturn(List.of());
        assertDoesNotThrow(() -> service.getSwapCandidates("GV001", 88L));
    }

    @Test
    @DisplayName("ESS-56: gợi ý đổi ca bỏ lọc bộ môn khi GV hiện tại không xác định")
    void getSwapCandidates_UnknownTeacherWithSession_SkipsSubjectPolicy() {
        Invigilator candidate = inv(2L, "GV002", "ThS. B", 2L, 20L, 8);
        ExamSession examSession = session(88L, LocalDate.of(2026, 12, 25), 1, inv(1L, "GV001", "Assigned original", 1L, 10L, 8));
        when(invigilatorRepository.findByTeacherCode("GV404")).thenReturn(Optional.empty());
        when(examSessionRepository.findById(88L)).thenReturn(Optional.of(examSession));
        when(invigilatorRepository.findAll()).thenReturn(List.of(candidate));
        when(examSessionRepository.countByExamScheduleIdAndInvigilatorId(7L, 2L)).thenReturn(1L);
        when(examSessionRepository.findByInvigilatorId(2L)).thenReturn(List.of());
        when(facultyNameResolver.resolve(2L)).thenReturn("Toán & Thống kê");

        List<EligibleReplacementOptionDTO> result =
                service.getSwapCandidates("GV404", 88L);
        assertEquals(1, result.size());
    }

    private static final class LectureStub {
        static void stubEmptyBusy(LecturerBusyTimeRepository repo, Long... teacherIds) {
            for (Long id : teacherIds) {
                when(repo.findByTeacherIdOrderByBusyDateAscBusySlotAsc(id)).thenReturn(List.of());
            }
        }
    }

    @Test
    @DisplayName("ESS-56: formatStatusLabel xử lý null/rỗng/không xác định và setClock null an toàn")
    void formatStatusLabelAndClockHelpers_HandleEdgeValues() {
        assertEquals("", WithdrawalRequestService.formatStatusLabel(null));
        assertEquals("", WithdrawalRequestService.formatStatusLabel("  "));
        assertEquals("Chờ GV xác nhận", WithdrawalRequestService.formatStatusLabel(" pending_peer "));
        assertEquals("Chờ Khảo thí duyệt", WithdrawalRequestService.formatStatusLabel("PENDING"));
        assertEquals("Đã duyệt", WithdrawalRequestService.formatStatusLabel("APPROVED"));
        assertEquals("Từ chối", WithdrawalRequestService.formatStatusLabel("REJECTED"));
        assertEquals("CUSTOM", WithdrawalRequestService.formatStatusLabel("CUSTOM"));

        assertDoesNotThrow(() -> {
            service.setClock(null);
            service.setClock(java.time.Clock.systemDefaultZone());
        });
    }

    @Test
    void peerCannotConfirmHistoricalGeneralWrittenRoomWithTwoProctors() {
        Invigilator requester = inv(1L, "GV001", "GV A", 1L, 10L, 8);
        Invigilator second = inv(3L, "GV003", "GV C", 1L, 20L, 8);
        Invigilator peer = inv(2L, "GV002", "GV B", 1L, 10L, 8);
        ExamSession legacy = session(88L, LocalDate.now().plusDays(10), 1, requester, second);
        legacy.getSubject().setGeneral(true);
        legacy.getSubject().setExamFormat("MULTIPLE_CHOICE");
        WithdrawRequest req = WithdrawRequest.builder().id(100L).teacherId(1L).sessionId(88L)
                .proposedSubstituteId(2L).status("PENDING_PEER").build();
        when(invigilatorRepository.findByTeacherCode("GV002")).thenReturn(Optional.of(peer));
        when(withdrawRequestRepository.findSessionIdByRequestId(100L)).thenReturn(Optional.of(88L));
        when(examSessionRepository.findByIdForUpdate(88L)).thenReturn(Optional.of(legacy));
        when(withdrawRequestRepository.findByIdForUpdate(100L)).thenReturn(Optional.of(req));

        var ex = assertThrows(BusinessException.class, () -> service.confirmPeerSwap("GV002", 100L));
        assertEquals(409, ex.getCode());
        assertTrue(ex.getMessage().contains("cán bộ khảo thí"));
        assertEquals("PENDING_PEER", req.getStatus());
        assertNull(req.getPeerConfirmedAt());
        assertEquals(List.of(requester, second), legacy.getInvigilators());
        verify(withdrawRequestRepository, never()).save(any());
    }
}
