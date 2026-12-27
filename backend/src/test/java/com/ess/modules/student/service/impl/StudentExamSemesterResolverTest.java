package com.ess.modules.student.service.impl;

import com.ess.modules.student.dto.StudentPersonalExamDTO;
import com.ess.modules.schedule.repository.ExamScheduleRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StudentExamSemesterResolverTest {

    @Mock
    private ExamScheduleRepository examScheduleRepository;

    @Test
    @DisplayName("ESS-178: hai kỳ cùng ngày bắt đầu và cùng chứa hôm nay -> tiêu chí phụ tên học kỳ, không theo thứ tự đăng ký")
    void resolveCurrentSemester_StableTieBreakWhenTermsStartSameDay() {
        StudentExamFilter filter = mock(StudentExamFilter.class);
        when(filter.normalizeFilter(anyString())).thenAnswer(invocation -> invocation.getArgument(0));
        when(examScheduleRepository.findAll()).thenReturn(List.of());

        StudentExamSemesterResolver resolver = new StudentExamSemesterResolver(examScheduleRepository, filter);
        LocalDate examDate = LocalDate.of(2026, 12, 20);
        StudentPersonalExamDTO hk1 = StudentPersonalExamDTO.builder()
                .academicTerm("HK1 2026-2027")
                .examDate(examDate.toString())
                .build();
        StudentPersonalExamDTO hk2 = StudentPersonalExamDTO.builder()
                .academicTerm("HK2 2026-2027")
                .examDate(examDate.toString())
                .build();

        // Đăng ký đảo thứ tự: HK2 trước, HK1 sau; kết quả phải vẫn là HK1.
        assertThat(resolver.resolveCurrentSemester(List.of(hk2, hk1)))
                .isEqualTo("HK1 2026-2027");
        assertThat(resolver.resolveCurrentSemester(List.of(hk1, hk2)))
                .isEqualTo("HK1 2026-2027");
    }
}