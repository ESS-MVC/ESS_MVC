package com.ess.modules.student.service.impl;

import com.ess.modules.auth.entity.User;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentProfileDTO;
import com.ess.modules.student.entity.Student;
import com.ess.modules.student.entity.StudentRegistration;
import com.ess.modules.student.mapper.StudentMapper;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.StudentRepository;
import com.ess.modules.student.service.StudentService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/** Dựng hồ sơ sinh viên từ dữ liệu tài khoản, đăng ký môn và lịch thi. */
@Service
@RequiredArgsConstructor
public class StudentProfileQueryService {

    private final StudentRegistrationRepository registrationRepository;
    private final StudentRepository studentRepository;
    private final UserRepository userRepository;
    private final StudentService studentService;
    private final StudentMapper studentMapper;

    public StudentProfileDTO getMyProfile(String mssv) {
        String code = mssv != null ? mssv.trim() : "";
        Student student = studentRepository.findByStudentCode(code).orElse(null);
        List<StudentRegistration> regs = registrationRepository.findByMssv(code);
        User user = userRepository.findByUsername(code).orElse(null);
        List<StudentDTO> allRegistrations = studentService.getRegistrationsByMssv(code);

        StudentRegistration firstReg = regs.isEmpty() ? null : regs.get(0);

        String fullName = firstNonBlank(
                student != null ? student.getFullName() : null,
                firstReg != null ? firstReg.getFullName() : null,
                user != null ? user.getFullName() : null,
                code
        );
        String classGroup = firstNonBlank(
                student != null ? student.getClassName() : null,
                firstReg != null ? firstReg.getClassGroup() : null
        );
        String faculty = firstNonBlank(
                student != null ? student.getFaculty() : null,
                firstReg != null ? firstReg.getFaculty() : null
        );
        String major = firstReg != null ? firstReg.getMajor() : null;
        String email = user != null ? user.getEmail() : null;
        String cohort = studentMapper.resolveCohortLabel(
                classGroup,
                code,
                student != null ? student.getCohortYear() : null
        );

        int scheduledCount = (int) regs.stream()
                .filter(reg -> reg.getExamSession() != null)
                .filter(reg -> !StudentExamScheduleVisibility.isHiddenFromStudent(
                        reg.getExamSession().getExamSchedule()))
                .count();

        List<StudentDTO> sanitizedRegistrations = StudentExamScheduleVisibility.studentFacingRegistrations(allRegistrations);

        return StudentProfileDTO.builder()
                .mssv(code)
                .fullName(fullName)
                .classGroup(classGroup)
                .cohort(cohort)
                .faculty(faculty)
                .major(major)
                .email(email)
                .totalSubjects(sanitizedRegistrations.size())
                .scheduledSubjects(scheduledCount)
                .registrations(sanitizedRegistrations)
                .build();
    }

    private String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) {
                return v.trim();
            }
        }
        return null;
    }
}
