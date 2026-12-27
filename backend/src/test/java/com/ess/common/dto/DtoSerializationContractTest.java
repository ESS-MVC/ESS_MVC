package com.ess.common.dto;

import com.ess.modules.auth.dto.UserDTO;
import com.ess.modules.constraint.dto.ConstraintDTO;
import com.ess.modules.lecturer.dto.LecturerDTO;
import com.ess.modules.student.dto.StudentDTO;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DtoSerializationContractTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Test
    void userDtoPreservesIsLockedPropertyName() throws Exception {
        UserDTO dto = UserDTO.builder()
                .id(1L)
                .username("admin")
                .isLocked(true)
                .build();

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(dto));

        assertTrue(json.has("isLocked"), "UserDTO must serialize 'isLocked' instead of stripping 'is'");
        assertFalse(json.has("locked"));
        assertTrue(json.get("isLocked").asBoolean());
    }

    @Test
    void lecturerDtoPreservesIsActivePropertyNameInBothDirections() throws Exception {
        LecturerDTO dto = LecturerDTO.builder()
                .id(10L)
                .teacherCode("GV010")
                .fullName("Nguyễn Văn A")
                .maxDutySlots(6)
                .isActive(true)
                .build();

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(dto));
        assertTrue(json.has("isActive"), "LecturerDTO must serialize 'isActive' instead of 'active'");
        assertFalse(json.has("active"));
        assertTrue(json.get("isActive").asBoolean());

        LecturerDTO deserialized = objectMapper.readValue(
                "{\"teacherCode\":\"GV010\",\"fullName\":\"Nguyễn Văn A\",\"maxDutySlots\":6,\"isActive\":true}",
                LecturerDTO.class
        );
        assertTrue(deserialized.isActive());
    }

    @Test
    void studentDtoSerializesOnlyPrefixedBooleanPropertiesWithoutDuplicates() throws Exception {
        StudentDTO dto = StudentDTO.builder()
                .id(1L)
                .mssv("4651050122")
                .fullName("Trương Văn Khôi")
                .isRetake(true)
                .isAccelerated(false)
                .isCrossEnrolled(true)
                .build();

        String jsonString = objectMapper.writeValueAsString(dto);
        JsonNode json = objectMapper.readTree(jsonString);

        // Verify prefixes exist
        assertTrue(json.has("isRetake"), "JSON must have 'isRetake'");
        assertTrue(json.has("isAccelerated"), "JSON must have 'isAccelerated'");
        assertTrue(json.has("isCrossEnrolled"), "JSON must have 'isCrossEnrolled'");

        // Verify NO duplicate unprefixed fields (BUG-INT-05)
        assertFalse(json.has("retake"), "JSON must NOT have duplicate unprefixed 'retake'");
        assertFalse(json.has("accelerated"), "JSON must NOT have duplicate unprefixed 'accelerated'");
        assertFalse(json.has("crossEnrolled"), "JSON must NOT have duplicate unprefixed 'crossEnrolled'");

        // Verify values
        assertTrue(json.get("isRetake").asBoolean());
        assertFalse(json.get("isAccelerated").asBoolean());
        assertTrue(json.get("isCrossEnrolled").asBoolean());
    }

    @Test
    void constraintDtoPreservesIsHardAndIsEnabledInBothDirections() throws Exception {
        ConstraintDTO dto = ConstraintDTO.builder()
                .constraintCode("HC-01")
                .description("No student overlap")
                .isHard(true)
                .penaltyWeight(100)
                .isEnabled(true)
                .build();

        JsonNode json = objectMapper.readTree(objectMapper.writeValueAsString(dto));
        assertTrue(json.has("isHard"));
        assertTrue(json.has("isEnabled"));
        assertFalse(json.has("hard"));
        assertFalse(json.has("enabled"));
        assertTrue(json.get("isHard").asBoolean());
        assertTrue(json.get("isEnabled").asBoolean());

        ConstraintDTO fromPrefixed = objectMapper.readValue(
                "{\"constraintCode\":\"HC-01\",\"isHard\":true,\"penaltyWeight\":100,\"isEnabled\":true}",
                ConstraintDTO.class
        );
        assertTrue(fromPrefixed.isHard());
        assertTrue(fromPrefixed.isEnabled());

        ConstraintDTO fromUnprefixed = objectMapper.readValue(
                "{\"constraintCode\":\"HC-02\",\"hard\":true,\"penaltyWeight\":80,\"enabled\":true}",
                ConstraintDTO.class
        );
        assertTrue(fromUnprefixed.isHard());
        assertTrue(fromUnprefixed.isEnabled());
    }
}
