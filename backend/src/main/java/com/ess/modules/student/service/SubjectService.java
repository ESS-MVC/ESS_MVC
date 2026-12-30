package com.ess.modules.student.service;

import com.ess.common.dto.ExcelImportResultDTO;
import com.ess.common.dto.PageResponse;
import com.ess.modules.room.dto.WorkbookValidation;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.dto.SubjectResourceWarningDTO;

import org.springframework.web.multipart.MultipartFile;

import java.util.List;

public interface SubjectService {

    List<SubjectDTO> getAllSubjects();

    List<SubjectDTO> searchSubjects(String faculty, String examFormat);

    PageResponse<SubjectDTO> searchSubjectsPaged(String faculty, String examFormat, int page, int size);

    PageResponse<SubjectDTO> searchSubjectsPaged(String faculty, String examFormat, String keyword, int page, int size);

    record WarningScope(Long id, String academicTerm, String status) {}
    List<WarningScope> resourceWarningScopes();
    List<SubjectResourceWarningDTO> checkSpecialRoomShortages(String academicTerm, Long scheduleId);

    SubjectDTO createSubject(SubjectDTO dto);

    SubjectDTO updateSubject(Long id, SubjectDTO dto);

    void deleteSubject(Long id);

    ExcelImportResultDTO importSubjectsFromExcel(MultipartFile file);

    ExcelImportResultDTO importCampusSubjectsFromExcel(MultipartFile file);
    WorkbookValidation previewSubjectsExcel(MultipartFile file);

    byte[] generateImportTemplate();

    byte[] generateImportTemplate(boolean includeResponsibleDepartment);

    byte[] exportSubjectsExcel(String faculty, String examFormat);

    byte[] exportSubjectsExcel(String faculty, String examFormat, boolean includeResponsibleDepartment);
}
