package com.ess.modules.lecturer.service;

import com.ess.modules.constraint.service.Hc07DepartmentPolicy;
import com.ess.modules.schedule.service.LifecycleSuccessAuditWriter;
import com.ess.modules.constraint.repository.ExamTimeframeConfigRepository;
import com.ess.modules.lecturer.repository.InvigilatorRepository;
import com.ess.modules.lecturer.repository.LecturerBusyTimeRepository;
import com.ess.modules.lecturer.repository.WithdrawRequestRepository;
import com.ess.modules.schedule.repository.ExamSessionRepository;


import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;

/** Lắp ráp các service nghiệp vụ rút/đổi ca cho unit test, tránh lặp cấu hình constructor. */
final class WithdrawalServiceTestFixture {

    private WithdrawalServiceTestFixture() {
    }

    static WithdrawalRequestService requestService(
            InvigilatorRepository invigilatorRepository,
            ExamSessionRepository examSessionRepository,
            WithdrawRequestRepository withdrawRequestRepository,
            LecturerBusyTimeRepository lecturerBusyTimeRepository,
            ExamTimeframeConfigRepository examTimeframeConfigRepository,
            FacultyNameResolver facultyNameResolver
    ) {
        WithdrawalEvidenceStorage evidenceStorage = new WithdrawalEvidenceStorage();
        ReplacementCandidateService replacementCandidateService = new ReplacementCandidateService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, facultyNameResolver);
        var hc07 = new Hc07DepartmentPolicy();

        replacementCandidateService.setHc07DepartmentPolicy(hc07);
        WithdrawalSubmissionService submissionService = new WithdrawalSubmissionService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                examTimeframeConfigRepository, lecturerBusyTimeRepository, evidenceStorage,
                replacementCandidateService);
        return new WithdrawalRequestService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                submissionService, replacementCandidateService);
    }

    static InvigilatorDutyService dutyService(
            InvigilatorRepository invigilatorRepository,
            ExamSessionRepository examSessionRepository,
            WithdrawRequestRepository withdrawRequestRepository,
            LecturerBusyTimeRepository lecturerBusyTimeRepository,
            ExamTimeframeConfigRepository examTimeframeConfigRepository,
            FacultyNameResolver facultyNameResolver,
            LifecycleSuccessAuditWriter auditLogService,
            WithdrawalEmailService withdrawalEmailService,
            TeacherDutyPortalService teacherDutyPortalService,
            TeacherDutyExportPortalService teacherDutyExportPortalService,
            String uploadDir
    ) {
        var hc07 = new Hc07DepartmentPolicy();

        return dutyServiceWithHc07(invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, examTimeframeConfigRepository, facultyNameResolver, auditLogService,
                withdrawalEmailService, teacherDutyPortalService, teacherDutyExportPortalService, uploadDir, hc07);
    }

    static InvigilatorDutyService dutyServiceWithHc07(
            InvigilatorRepository invigilatorRepository,
            ExamSessionRepository examSessionRepository,
            WithdrawRequestRepository withdrawRequestRepository,
            LecturerBusyTimeRepository lecturerBusyTimeRepository,
            ExamTimeframeConfigRepository examTimeframeConfigRepository,
            FacultyNameResolver facultyNameResolver,
            LifecycleSuccessAuditWriter auditLogService,
            WithdrawalEmailService withdrawalEmailService,
            TeacherDutyPortalService teacherDutyPortalService,
            TeacherDutyExportPortalService teacherDutyExportPortalService,
            String uploadDir,
            Hc07DepartmentPolicy hc07
    ) {
        WithdrawalEvidenceStorage evidenceStorage = new WithdrawalEvidenceStorage();
        ReplacementCandidateService replacementCandidateService = new ReplacementCandidateService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                lecturerBusyTimeRepository, facultyNameResolver);
        replacementCandidateService.setHc07DepartmentPolicy(hc07);
        WithdrawalSubmissionService submissionService = new WithdrawalSubmissionService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                examTimeframeConfigRepository, lecturerBusyTimeRepository, evidenceStorage,
                replacementCandidateService);
        // These existing facade units exercise approval business logic after the schedule route is authorized.
        // WithdrawalApprovalRosterRegressionTest exercises the real lock collaborator.
        WithdrawalApprovalScheduleLock scheduleLock = mock(WithdrawalApprovalScheduleLock.class);
        lenient().when(scheduleLock.lock(anyLong()))
                .thenReturn(mock(WithdrawalApprovalScheduleLock.LockedRoute.class));
        WithdrawalApprovalService approvalService = new WithdrawalApprovalService(
                withdrawRequestRepository, examSessionRepository, invigilatorRepository,
                lecturerBusyTimeRepository, auditLogService, withdrawalEmailService,
                replacementCandidateService, scheduleLock, examTimeframeConfigRepository);
        approvalService.setHc07DepartmentPolicy(hc07);
        WithdrawalAttachmentService attachmentService = new WithdrawalAttachmentService(
                withdrawRequestRepository, invigilatorRepository, examSessionRepository,
                examTimeframeConfigRepository, replacementCandidateService, evidenceStorage);
        InvigilatorDutyService service = new InvigilatorDutyService(
                invigilatorRepository, examSessionRepository, withdrawRequestRepository,
                teacherDutyPortalService, teacherDutyExportPortalService,
                submissionService, replacementCandidateService, approvalService, attachmentService);
        if (uploadDir != null) {
            service.setUploadDir(uploadDir);
        }
        return service;
    }
    static com.ess.modules.student.entity.Subject writtenSubject(String format) {
        return com.ess.modules.student.entity.Subject.builder().id(9900L).subjectCode("SYN-WITHDRAW")
                .subjectName("Synthetic written exam").isGeneral(true).examFormat(format).build();
    }

}
