package com.ess.modules.student.dto;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class StudentDTOTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    @DisplayName("[ESS-119] ObjectMapper serialize StudentDTO chỉ sinh đúng 3 key boolean isRetake, isAccelerated, isCrossEnrolled")
    void studentDTO_Serialization_ShouldNotDuplicateBooleanKeys() throws JsonProcessingException {
        StudentDTO dto = StudentDTO.builder()
                .mssv("4651050001")
                .fullName("Võ Thành Đạt")
                .isRetake(true)
                .isAccelerated(false)
                .isCrossEnrolled(true)
                .note("Sinh viên học ghép khác khoa")
                .build();

        String json = objectMapper.writeValueAsString(dto);
        JsonNode node = objectMapper.readTree(json);

        assertThat(node.has("isRetake")).isTrue();
        assertThat(node.get("isRetake").asBoolean()).isTrue();
        assertThat(node.has("isAccelerated")).isTrue();
        assertThat(node.get("isAccelerated").asBoolean()).isFalse();
        assertThat(node.has("isCrossEnrolled")).isTrue();
        assertThat(node.get("isCrossEnrolled").asBoolean()).isTrue();

        assertThat(node.has("retake")).isFalse();
        assertThat(node.has("accelerated")).isFalse();
        assertThat(node.has("crossEnrolled")).isFalse();

        assertThat(node.has("note")).isTrue();
        assertThat(node.get("note").asText()).isEqualTo("Sinh viên học ghép khác khoa");
    }
}
