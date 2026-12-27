package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.IncomingSwapRequestDTO;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import com.ess.modules.lecturer.dto.TeacherDutyDTO;
import com.ess.modules.lecturer.dto.TeacherPortalSummaryDTO;
import com.ess.modules.lecturer.entity.Invigilator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/**
 * Facade của cổng thông tin giảng viên (ESS-54): điều phối truy vấn lịch coi thi,
 * xuất file và đơn xin rút về các thành phần chuyên trách.
 */
@Service
@RequiredArgsConstructor
public class TeacherPortalServiceImpl implements TeacherPortalService {

    private final DutyQueryService dutyQueryService;
    private final WithdrawalRequestService withdrawalRequestService;
    private final DutyExcelExporter excelExporter;
    private final DutyPdfExporter pdfExporter;
    private final DutyIcsExporter icsExporter;

    void setUploadDir(String uploadDir) {
        withdrawalRequestService.setUploadDir(uploadDir);
    }

    @Override
    @Transactional(readOnly = true)
    public TeacherPortalSummaryDTO getMySummary(String teacherCode) {
        return dutyQueryService.getSummary(teacherCode);
    }

    @Override
    @Transactional(readOnly = true)
    public List<TeacherDutyDTO> getMyDuties(String teacherCode, TeacherDutyFilter filter) {
        Invigilator inv = dutyQueryService.findInvigilator(teacherCode);
        if (inv == null) {
            return List.of();
        }
        return dutyQueryService.loadDuties(inv, filter);
    }

    @Override
    @Transactional(readOnly = true)
    public List<MyWithdrawalRequestDTO> getMyWithdrawalRequests(String teacherCode) {
        return withdrawalRequestService.getMyRequests(teacherCode);
    }

    @Override
    @Transactional(rollbackFor = Exception.class, isolation = Isolation.READ_COMMITTED)
    public MyWithdrawalRequestDTO submitWithdrawalRequest(
            String teacherCode,
            Long sessionId,
            String reason,
            String suggestedReplacement,
            MultipartFile evidence
    ) {
        return withdrawalRequestService.submit(teacherCode, sessionId, reason, suggestedReplacement, evidence);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void cancelPendingWithdrawal(String teacherCode, Long requestId) {
        withdrawalRequestService.cancel(teacherCode, requestId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<EligibleReplacementOptionDTO> getSwapCandidates(String teacherCode, Long sessionId) {
        return withdrawalRequestService.getSwapCandidates(teacherCode, sessionId);
    }

    @Override
    @Transactional(readOnly = true)
    public List<IncomingSwapRequestDTO> getIncomingSwapRequests(String teacherCode) {
        return withdrawalRequestService.getIncomingSwapRequests(teacherCode);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MyWithdrawalRequestDTO confirmPeerSwap(String teacherCode, Long requestId) {
        return withdrawalRequestService.confirmPeerSwap(teacherCode, requestId);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public MyWithdrawalRequestDTO rejectPeerSwap(String teacherCode, Long requestId, String reason) {
        return withdrawalRequestService.rejectPeerSwap(teacherCode, requestId, reason);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportMyDutiesExcel(String teacherCode, TeacherDutyFilter filter) {
        return excelExporter.export(loadDutiesForExport(teacherCode, filter));
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportMyDutiesPdf(String teacherCode, TeacherDutyFilter filter) {
        Invigilator inv = dutyQueryService.findInvigilator(teacherCode);
        List<TeacherDutyDTO> duties = inv != null ? dutyQueryService.loadDuties(inv, filter) : List.of();
        return pdfExporter.export(inv, teacherCode, duties);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportMyDutiesIcs(String teacherCode, TeacherDutyFilter filter) {
        return icsExporter.export(loadDutiesForExport(teacherCode, filter));
    }

    private List<TeacherDutyDTO> loadDutiesForExport(String teacherCode, TeacherDutyFilter filter) {
        Invigilator inv = dutyQueryService.findInvigilator(teacherCode);
        return inv != null ? dutyQueryService.loadDuties(inv, filter) : List.of();
    }
}
