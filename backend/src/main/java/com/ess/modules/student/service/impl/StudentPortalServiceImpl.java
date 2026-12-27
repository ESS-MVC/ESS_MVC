package com.ess.modules.student.service.impl;

import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.dto.StudentProfileDTO;
import com.ess.modules.student.service.StudentPortalService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * Facade cổng thông tin sinh viên: điều phối tra cứu lịch thi, hồ sơ và xuất file
 * tới các thành phần chuyên trách.
 */
@Service
@RequiredArgsConstructor
public class StudentPortalServiceImpl implements StudentPortalService {

    public static final String EXAM_NOTE = StudentExamFormatPresenter.EXAM_NOTE;

    private final StudentExamLookupService lookupService;
    private final StudentExamScheduleQueryService scheduleQueryService;
    private final StudentProfileQueryService profileQueryService;
    private final StudentExamExcelExporter excelExporter;
    private final StudentExamPdfExporter pdfExporter;

    @Override
    @Transactional(readOnly = true)
    public List<StudentPersonalExamDTO> lookupExamScheduleByMssv(String mssv) {
        return lookupService.lookupExamScheduleByMssv(mssv);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentPersonalExamDTO> getMyExamSchedule(String mssv) {
        return scheduleQueryService.getMyExamSchedule(mssv);
    }

    @Override
    @Transactional(readOnly = true)
    public List<StudentPersonalExamDTO> getMyExamSchedule(
            String mssv,
            String semester,
            String batch,
            String date,
            Integer slot,
            String subject,
            String room,
            String faculty
    ) {
        return scheduleQueryService.getMyExamSchedule(
                mssv, semester, batch, date, slot, subject, room, faculty);
    }

    @Override
    @Transactional(readOnly = true)
    public StudentProfileDTO getMyProfile(String mssv) {
        return profileQueryService.getMyProfile(mssv);
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportMyExamScheduleExcel(String mssv) {
        return excelExporter.export(getMyExamSchedule(mssv));
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] exportMyExamSchedulePdf(String mssv) {
        StudentProfileDTO profile = getMyProfile(mssv);
        List<StudentPersonalExamDTO> exams = getMyExamSchedule(mssv);
        return pdfExporter.export(profile, exams);
    }
}
