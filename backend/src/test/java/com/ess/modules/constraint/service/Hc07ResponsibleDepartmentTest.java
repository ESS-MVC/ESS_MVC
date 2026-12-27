package com.ess.modules.constraint.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.student.dto.SubjectDTO;
import com.ess.modules.student.entity.Subject;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class Hc07ResponsibleDepartmentTest {
    private static final Invigilator A = Invigilator.builder().id(1L).teacherCode("A").departmentId(70L).build();
    private static final Invigilator B = Invigilator.builder().id(2L).teacherCode("B").departmentId(70L).build();

    @Test
    void requiresPositiveV32FieldAndTwoDistinctPeopleFromThatDepartment() {
        var policy = new Hc07DepartmentPolicy();
        assertThat(policy.resolve(subject(70L)).matchesPair(A, B)).isTrue();
        assertThat(policy.resolve(subject(70L)).matchesPair(A, A)).isFalse();
        assertThat(policy.resolve(subject(71L)).matchesPair(A, B)).isFalse();
        for (Long invalid : java.util.Arrays.asList(null, 0L, -1L)) {
            assertThat(policy.resolve(subject(invalid)).unresolved()).isTrue();
            assertThat(policy.resolve(subject(invalid)).matchesPair(A, B)).isFalse();
        }
    }

    @Test
    void essayNeedsDifferentDepartmentsAndMultipleChoiceDoesNotUseDepartment() {
        var written = subject(999L);
        var policy = new Hc07DepartmentPolicy();
        written.setExamFormat("ESSAY");
        var essay = policy.resolve(written);
        assertThat(essay.matchesPair(A, B)).isFalse();
        assertThat(essay.matchesPair(A, Invigilator.builder().id(3L).departmentId(71L).build())).isTrue();
        assertThat(essay.matchesPair(A, Invigilator.builder().id(3L).departmentId(0L).build())).isFalse();
        written.setExamFormat("MULTIPLE_CHOICE");
        assertThat(policy.resolve(written).applies()).isFalse();
    }

    @Test
    void apiPreservesBigintAsTextAndDistinguishesOmissionFromExplicitNull() throws Exception {
        var json = new ObjectMapper();
        assertThat(json.readValue("{}", SubjectDTO.class).isResponsibleDepartmentIdSupplied()).isFalse();
        var empty = json.readValue("{\"responsibleDepartmentId\":null}", SubjectDTO.class);
        assertThat(empty.isResponsibleDepartmentIdSupplied()).isTrue();
        assertThat(empty.getResponsibleDepartmentId()).isNull();
        var max = json.readValue("{\"responsibleDepartmentId\":\"9223372036854775807\"}", SubjectDTO.class);
        assertThat(max.getResponsibleDepartmentId()).isEqualTo(Long.MAX_VALUE);
        var encoded = json.readTree(json.writeValueAsString(max));
        assertThat(encoded.get("responsibleDepartmentId").textValue()).isEqualTo("9223372036854775807");
        assertThat(encoded.has("responsibleDepartmentIdSupplied")).isFalse();
        assertThat(json.readValue("{\"responsibleDepartmentId\":71001}", SubjectDTO.class)
                .getResponsibleDepartmentId()).isEqualTo(71001L);
        for (String bad : Set.of("1.5", "0", "-1", "\"0\"", "\"9223372036854775808\"", "true", "\"\"")) {
            assertThatThrownBy(() -> json.readValue("{\"responsibleDepartmentId\":" + bad + "}", SubjectDTO.class))
                    .isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
        }
    }

    private static Subject subject(Long department) {
        return Subject.builder().subjectCode("SYN-ORAL").examFormat("ORAL")
                .responsibleDepartmentId(department).build();
    }
}
