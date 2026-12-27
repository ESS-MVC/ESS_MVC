package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.dto.EligibleReplacementOptionDTO;
import com.ess.modules.lecturer.dto.IncomingSwapRequestDTO;
import com.ess.modules.lecturer.dto.MyWithdrawalRequestDTO;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

/** Nghiệp vụ đơn xin rút/đổi ca coi thi dành cho portal giảng viên. */
public interface TeacherWithdrawalPortalService {

    List<MyWithdrawalRequestDTO> getMyWithdrawalRequests(String teacherCode);

    default MyWithdrawalRequestDTO submitWithdrawalRequest(
            String teacherCode,
            Long sessionId,
            String reason,
            String suggestedReplacement
    ) {
        return submitWithdrawalRequest(teacherCode, sessionId, reason, suggestedReplacement, null);
    }

    MyWithdrawalRequestDTO submitWithdrawalRequest(
            String teacherCode,
            Long sessionId,
            String reason,
            String suggestedReplacement,
            MultipartFile evidence
    );

    void cancelPendingWithdrawal(String teacherCode, Long requestId);

    List<EligibleReplacementOptionDTO> getSwapCandidates(String teacherCode, Long sessionId);

    List<IncomingSwapRequestDTO> getIncomingSwapRequests(String teacherCode);

    MyWithdrawalRequestDTO confirmPeerSwap(String teacherCode, Long requestId);

    MyWithdrawalRequestDTO rejectPeerSwap(String teacherCode, Long requestId, String reason);
}
