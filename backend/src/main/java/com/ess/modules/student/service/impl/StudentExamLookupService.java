package com.ess.modules.student.service.impl;

import com.ess.common.exception.BusinessException;
import com.ess.common.exception.ResourceNotFoundException;
import com.ess.modules.auth.repository.UserRepository;
import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.student.repository.StudentRegistrationRepository;
import com.ess.modules.student.repository.StudentRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.List;

/** Tra cứu lịch thi theo MSSV kèm kiểm tra sinh viên tồn tại và đúng vai trò. */
@Service
@RequiredArgsConstructor
public class StudentExamLookupService {

    private final StudentRepository studentRepository;
    private final StudentRegistrationRepository registrationRepository;
    private final UserRepository userRepository;
    private final StudentExamScheduleQueryService scheduleQueryService;

    public List<StudentPersonalExamDTO> lookupExamScheduleByMssv(String mssv) {
        if (mssv == null || mssv.isBlank()) {
            throw new BusinessException("Vui lòng nhập mã số sinh viên (MSSV)");
        }
        String code = mssv.trim();
        boolean hasStudentRecord = studentRepository.findByStudentCode(code).isPresent()
                || !registrationRepository.findByMssv(code).isEmpty();
        if (!hasStudentRecord) {
            throw new ResourceNotFoundException("Không tìm thấy sinh viên với MSSV: " + code);
        }
        var account = userRepository.findByUsername(code);
        if (account.isPresent() && (account.get().getRole() == null
                || !"ROLE_STUDENT".equalsIgnoreCase(account.get().getRole().getRoleName()))) {
            throw new ResourceNotFoundException("Không tìm thấy sinh viên với MSSV: " + code);
        }
        return scheduleQueryService.getMyExamSchedule(code);
    }
}
