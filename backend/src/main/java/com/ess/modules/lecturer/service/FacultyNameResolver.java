package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** Tra cứu tên Khoa từ danh mục faculties (V23) thay vì hardcode. */
@Component
@RequiredArgsConstructor
public class FacultyNameResolver {

    private final FacultyRepository facultyRepository;

    public String resolve(Long facultyId) {
        if (facultyId == null) return "";
        return facultyRepository.findById(facultyId)
                .map(Faculty::getName)
                .orElse("Khoa " + facultyId);
    }

    public String resolveByCode(String code) {
        if (code == null || code.isBlank()) return "";
        String trimmed = code.trim();
        return facultyRepository.findByCodeIgnoreCase(trimmed)
                .map(Faculty::getName)
                .orElse("Khoa " + trimmed);
    }
}
