package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Faculty;
import com.ess.modules.lecturer.repository.FacultyRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("[ESS-54] V23 faculties lookup tests")
class FacultyNameResolverTest {

    @Mock
    private FacultyRepository facultyRepository;

    @InjectMocks
    private FacultyNameResolver resolver;

    @Test
    @DisplayName("V23: đổi tên Khoa trong DB thì tên hiển thị mới được trả về ngay")
    void resolve_WhenFacultyRenamed_ShouldReturnUpdatedNameFromDatabase() {
        when(facultyRepository.findById(2L))
                .thenReturn(Optional.of(Faculty.builder().id(2L).code("TOAN").name("Khoa Toán - Thống kê").build()));
        when(facultyRepository.findByCodeIgnoreCase("toan"))
                .thenReturn(Optional.of(Faculty.builder().id(2L).code("TOAN").name("Khoa Toán - Thống kê").build()));

        assertThat(resolver.resolve(2L)).isEqualTo("Khoa Toán - Thống kê");
        assertThat(resolver.resolveByCode("toan")).isEqualTo("Khoa Toán - Thống kê");
    }

    @Test
    @DisplayName("V23: mã Khoa rỗng/null trả về chuỗi rỗng an toàn, không gọi DB")
    void resolveByCode_WhenBlankCode_ShouldReturnEmptyWithoutQuerying() {
        assertThat(resolver.resolveByCode(null)).isEmpty();
        assertThat(resolver.resolveByCode("   ")).isEmpty();
        assertThat(resolver.resolve(null)).isEmpty();
    }

    @Test
    @DisplayName("V23: mã Khoa không tồn tại trả về fallback 'Khoa <mã>'")
    void resolveByCode_WhenCodeDoesNotExist_ShouldReturnFallback() {
        when(facultyRepository.findByCodeIgnoreCase("KHONGCO")).thenReturn(Optional.empty());

        assertThat(resolver.resolveByCode(" KHONGCO ")).isEqualTo("Khoa KHONGCO");
    }

    @Test
    @DisplayName("V23: id Khoa không tồn tại trả về fallback 'Khoa <id>'")
    void resolve_WhenIdDoesNotExist_ShouldReturnFallback() {
        when(facultyRepository.findById(99L)).thenReturn(Optional.empty());

        assertThat(resolver.resolve(99L)).isEqualTo("Khoa 99");
    }
}
