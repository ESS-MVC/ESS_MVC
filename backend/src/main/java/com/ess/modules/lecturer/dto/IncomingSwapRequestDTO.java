package com.ess.modules.lecturer.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/**
 * Dữ liệu tối thiểu cho hộp thư đến của giảng viên được đề xuất đổi ca (ESS-56).
 * Không trả ghi chú xử lý, thông tin giảng viên thay thế hay ID phân công nội bộ.
 */
@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonInclude(JsonInclude.Include.NON_NULL)
public class IncomingSwapRequestDTO {
    private Long id;
    private Long sessionId;
    private String subjectCode;
    private String subjectName;
    private String examDate;
    private int timeSlot;
    private String roomCode;
    private String reason;
    private String status;
    private String statusLabel;
    private String requesterName;
    private String requesterCode;
}
