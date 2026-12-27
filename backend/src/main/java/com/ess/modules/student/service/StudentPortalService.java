package com.ess.modules.student.service;

import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.dto.StudentProfileDTO;

import java.util.List;

public interface StudentPortalService {

    List<StudentPersonalExamDTO> getMyExamSchedule(String mssv);

    List<StudentPersonalExamDTO> getMyExamSchedule(
            String mssv,
            String semester,
            String batch,
            String date,
            Integer slot,
            String subject,
            String room,
            String faculty
    );

    List<StudentPersonalExamDTO> lookupExamScheduleByMssv(String mssv);

    StudentProfileDTO getMyProfile(String mssv);

    byte[] exportMyExamScheduleExcel(String mssv);

    byte[] exportMyExamSchedulePdf(String mssv);
}
