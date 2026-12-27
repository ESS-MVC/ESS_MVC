package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.dto.FacultyDTO;
import com.ess.modules.lecturer.repository.FacultyRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import java.util.List;

/** Danh mục Khoa là nguồn dữ liệu dùng chung; controller không truy cập repository trực tiếp. */
@Service
@RequiredArgsConstructor
public class FacultyService {

    private final FacultyRepository facultyRepository;

    public List<FacultyDTO> getFaculties() {
        return facultyRepository.findAll(Sort.by(Sort.Direction.ASC, "id")).stream()
                .map(FacultyService::toDto)
                .toList();
    }

    private static FacultyDTO toDto(com.ess.modules.lecturer.entity.Faculty faculty) {
        return FacultyDTO.builder()
                .id(faculty.getId())
                .code(faculty.getCode())
                .name(faculty.getName())
                .build();
    }
}
