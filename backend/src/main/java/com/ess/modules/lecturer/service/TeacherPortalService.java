package com.ess.modules.lecturer.service;

/**
 * Facade tổng hợp các cổng nghiệp vụ giảng viên.
 * Caller nên phụ thuộc trực tiếp vào một trong các interface chuyên trách theo nhu cầu sử dụng.
 */
public interface TeacherPortalService
        extends TeacherDutyPortalService, TeacherWithdrawalPortalService, TeacherDutyExportPortalService {
}
