package com.ess.modules.student.service;

import com.ess.modules.student.dto.StudentDTO;
import com.ess.modules.student.dto.StudentImportResultResponse;
import com.ess.modules.student.dto.UpdateStudentRegistrationRequest;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface StudentService {

    List<StudentDTO> getRegistrationsByMssv(String mssv);

    List<StudentDTO> getAllRegistrations();

    StudentDTO updateRegistration(Long id, UpdateStudentRegistrationRequest request);

    List<StudentDTO> flagRetakeAndAcceleratedStudents(List<StudentDTO> studentList);

    int importStudentsFromExcel(MultipartFile file);

    StudentImportResultResponse importStudentsFromExcel(MultipartFile file, String semesterId);
}
