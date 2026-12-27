package com.ess.modules.lecturer.controller;

import com.ess.common.dto.ApiResponse;
import com.ess.modules.lecturer.dto.FacultyDTO;
import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import com.ess.modules.lecturer.service.FacultyService;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.ResponseEntity;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class FacultyControllerTest {

    @Mock
    private FacultyRepository facultyRepository;

    @Test
    @DisplayName("Danh mục Khoa trả về đúng dữ liệu từ bảng faculties, không hardcode")
    void getFaculties_ShouldReturnSharedDatabaseCatalog() {
        when(facultyRepository.findAll(org.mockito.ArgumentMatchers.any(org.springframework.data.domain.Sort.class)))
                .thenReturn(List.of(
                        Faculty.builder().id(1L).code("CNTT").name("Công nghệ Thông tin").build(),
                        Faculty.builder().id(3L).code("KTKT").name("Kinh tế & Kế toán").build()));

        FacultyController controller = new FacultyController(new FacultyService(facultyRepository));
        ResponseEntity<ApiResponse<List<FacultyDTO>>> response = controller.getFaculties();

        assertEquals(200, response.getStatusCode().value());
        assertNotNull(response.getBody());
        List<FacultyDTO> data = response.getBody().getData();
        assertEquals(2, data.size());
        assertEquals("KTKT", data.get(1).getCode());
        assertEquals("Kinh tế & Kế toán", data.get(1).getName());
    }
}
