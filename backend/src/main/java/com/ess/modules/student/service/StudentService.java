package com.ess.modules.student.service;

import com.ess.common.enums.EnrollmentType;
import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentScopedPreview;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface StudentService {

    List<StudentDTO> getRegistrationsByMssv(String mssv);

    List<StudentDTO> getAllRegistrations();

    Page<StudentDTO> getManagementPage(String keyword, String semesterId, EnrollmentType type, Pageable pageable);

    StudentDTO updateRegistration(Long id, UpdateStudentRegistrationRequest request);

    List<StudentDTO> flagRetakeAndAcceleratedStudents(List<StudentDTO> studentList);

    WorkbookValidation previewFullStudentExcel(MultipartFile file, String semesterId);
    StudentScopedPreview previewQuickStudentExcel(MultipartFile file);
    WorkbookValidation previewQuickStudentExcel(MultipartFile file, Long expectedScheduleId, String expectedSemesterId);
    int importQuickStudentExcel(MultipartFile file, Long expectedScheduleId, String expectedSemesterId);

    int importStudentsFromExcel(MultipartFile file);

    StudentImportResultResponse importStudentsFromExcel(MultipartFile file, String semesterId);
}
