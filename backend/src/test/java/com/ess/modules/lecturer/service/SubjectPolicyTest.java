package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.student.entity.Subject;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("SubjectPolicy dùng chung cho nhập liệu, Solver, Validator và màn hình")
class SubjectPolicyTest {

    @Test
    void normalizationRemainsByteEquivalentToLegacyForAsciiVietnameseUnicodeAndMalformedText() throws Exception {
        var canonicalize = SubjectPolicy.class.getDeclaredMethod("canonicalize", String.class);
        canonicalize.setAccessible(true);
        var samples = new java.util.ArrayList<String>(java.util.Arrays.asList(
                null, "", " ", "cntt", "tieng anh 1", "toan cao cap", "va", "va va", "va toan",
                "toan va thong ke", "van hoc", "khoa CNTT", "Khoa Toán & Thống kê", "Kinh tế và Kế toán",
                "ĐIỆN", "điện", "Thực hành", "Vấn đáp", " a  b ", "\tKhoa\nToán\r\n",
                "a\u00a0b", "a\u2003b", "e\u0301", "A\u0301", "123", "abc-xyz", "Môn 😃 thử",
                "\u0661\u0662", "x&y", "x va va y", "x va va ", "ạ đ á  "));
        var random = new java.util.Random(73L);
        String[] fragments = {"a", "v", "va", "1", "Z", " ", "\t", "đ", "ấ", "e\u0301", "&", "-", "_", "\u00a0", "😃", "\n"};
        for (int i = 0; i < 700; i++) {
            var value = new StringBuilder();
            for (int j = 0; j < random.nextInt(12); j++) {
                value.append(fragments[random.nextInt(fragments.length)]);
            }
            samples.add(value.toString());
        }
        for (String raw : samples) {
            assertEquals(legacyFold(raw), SubjectPolicy.fold(raw), "fold input=" + raw);
            assertEquals(legacyCanonicalize(raw), canonicalize.invoke(null, (Object) raw), "canonical input=" + raw);
        }
    }

    private static String legacyFold(String raw) {
        if (raw == null) {
            return "";
        }
        String normalized = java.text.Normalizer.normalize(raw.trim().toLowerCase(java.util.Locale.ROOT),
                java.text.Normalizer.Form.NFD).replaceAll("\\p{M}+", "").replace('đ', 'd');
        return normalized.replaceAll("\\s+", " ").trim();
    }

    private static String legacyCanonicalize(String raw) {
        String folded = legacyFold(raw).replace("&", " va ");
        var sb = new StringBuilder();
        boolean lastSpace = true;
        for (int i = 0; i < folded.length(); i++) {
            char c = folded.charAt(i);
            if (Character.isLetterOrDigit(c)) {
                sb.append(c);
                lastSpace = false;
            } else if (!lastSpace) {
                sb.append(' ');
                lastSpace = true;
            }
        }
        return sb.toString().trim().replaceAll("(^|\\s)va(?=\\s|$)", " ")
                .replaceAll("\\s+", " ").trim();
    }

    @Test
    @DisplayName("Chuẩn hóa và hiển thị hình thức thi thống nhất")
    void parseAndDisplayExamFormat_ShouldUseSingleRule() {
        assertEquals("COMPUTER_PRACTICE", SubjectPolicy.parseExamFormat("Thực hành máy tính"));
        assertEquals("COMPUTER_PRACTICE", SubjectPolicy.parseExamFormat("COMPUTER_PRACTICE"));
        assertEquals("ORAL", SubjectPolicy.parseExamFormat("Vấn đáp"));
        assertEquals("THEORY", SubjectPolicy.parseExamFormat("Lý thuyết"));
        assertEquals("ESSAY", SubjectPolicy.parseExamFormat("Tự luận"));
        assertNull(SubjectPolicy.parseExamFormat("không xác định"));

        assertEquals("Thực hành máy tính", SubjectPolicy.displayExamFormat("COMPUTER_PRACTICE"));
        assertEquals("Vấn đáp", SubjectPolicy.displayExamFormat("ORAL"));
        assertEquals("Tự luận / Lý thuyết", SubjectPolicy.displayExamFormat(null));
    }

    @Test
    @DisplayName("Danh mục Khoa V23 ánh xạ duy nhất sang mã Solver và nhận diện từ tên/mã")
    void facultyCatalog_ShouldResolveAndMapConsistently() {
        assertEquals(1L, SubjectPolicy.resolveV23FacultyIdFromText("CNTT"));
        assertEquals(2L, SubjectPolicy.resolveV23FacultyIdFromText("Toán & Thống kê"));
        assertEquals(3L, SubjectPolicy.resolveV23FacultyIdFromText("Kinh tế & Kế toán"));
        assertEquals(4L, SubjectPolicy.resolveV23FacultyIdFromText("Kỹ thuật"));
        assertEquals(5L, SubjectPolicy.resolveV23FacultyIdFromText("Ngoại ngữ"));
        assertNull(SubjectPolicy.resolveV23FacultyIdFromText("Khoa không tồn tại"));

        assertEquals(1L, SubjectPolicy.toSolverFacultyId(1L));
        assertEquals(4L, SubjectPolicy.toSolverFacultyId(2L));
        assertEquals(2L, SubjectPolicy.toSolverFacultyId(3L));
        assertEquals(5L, SubjectPolicy.toSolverFacultyId(4L));
        assertEquals(3L, SubjectPolicy.toSolverFacultyId(5L));
    }

    @Test
    @DisplayName("Quy tắc phòng máy và cặp giám thị dùng chung Solver/Validator")
    void subjectRequirementsAndPairMatching_ShouldBeConsistent() {
        Subject practice = Subject.builder()
                .subjectName("Thực hành mạng")
                .examFormat("COMPUTER_PRACTICE")
                .faculty("Công nghệ Thông tin")
                .isGeneral(false)
                .build();
        Invigilator first = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).build();
        Invigilator same = Invigilator.builder().id(2L).facultyId(1L).departmentId(10L).build();
        Invigilator otherDept = Invigilator.builder().id(3L).facultyId(1L).departmentId(20L).build();

        assertTrue(SubjectPolicy.requiresComputerLab(practice));
        assertTrue(SubjectPolicy.requiresDepartmentProctors(practice));
        assertTrue(SubjectPolicy.matchesPair(practice, first, same));
        assertFalse(SubjectPolicy.matchesPair(practice, first, otherDept));
    }

    @Test
    @DisplayName("HC-06: known subjects need verified faculty IDs; unknown subject ownership is rejected")
    void matchesPairRejectsMissingOrUnknownFacultyIds() {
        Subject practice = Subject.builder()
                .subjectName("Thực hành mạng")
                .examFormat("COMPUTER_PRACTICE")
                .faculty("CNTT")
                .isGeneral(false)
                .build();
        Invigilator first = Invigilator.builder().id(1L).facultyId(1L).departmentId(10L).build();
        Invigilator missingFaculty = Invigilator.builder().id(2L).facultyId(null).departmentId(10L).build();

        Invigilator verified = Invigilator.builder().id(3L).facultyId(1L).departmentId(10L).build();
        Invigilator wrongFaculty = Invigilator.builder().id(4L).facultyId(4L).departmentId(10L).build();
        Subject noResponsibleFaculty = Subject.builder().subjectName("Legacy unknown faculty")
                .examFormat("THEORY").faculty("Unmapped fixture").isGeneral(false).build();

        assertFalse(SubjectPolicy.matchesPair(practice, first, missingFaculty));
        assertFalse(SubjectPolicy.matchesPair(practice, missingFaculty, first));
        assertFalse(SubjectPolicy.matchesPair(practice, first, wrongFaculty));
        assertTrue(SubjectPolicy.matchesPair(practice, first, verified));
        assertFalse(SubjectPolicy.matchesPairFaculty(noResponsibleFaculty, first, missingFaculty));
        assertFalse(SubjectPolicy.matchesPairFaculty(noResponsibleFaculty, first, verified));
        assertFalse(SubjectPolicy.matchesFacultyForSubject(noResponsibleFaculty, verified, first));
    }

    @Test
    @DisplayName("toSolverFacultyId giữ tách biệt Kỹ thuật (5) và nhóm Toán/Vật lý/Sư phạm (4)")
    void solverFacultyMappingAvoidsKStaffCollision() {
        assertEquals(5L, SubjectPolicy.toSolverFacultyId(4L));
        assertEquals(4L, SubjectPolicy.toSolverFacultyId(2L));
        assertEquals(7L, SubjectPolicy.resolveSubjectSolverFacultyId("Vật lý"));
        assertEquals(7L, SubjectPolicy.resolveSubjectSolverFacultyId("Sư phạm"));
        assertEquals(7L, SubjectPolicy.toSolverFacultyId(7L));
        assertNotEquals(SubjectPolicy.resolveSubjectSolverFacultyId("Vật lý"),
                SubjectPolicy.resolveSubjectSolverFacultyId("Toán"));
        assertEquals(6L, SubjectPolicy.resolveSubjectSolverFacultyId("Triết học"));
    }

    @Test
    void ordinaryGeneralAndNamedSrsMappingsUseVerifiedOwnerOnly() {
        Subject ordinary = Subject.builder().subjectName("General synthetic").isGeneral(true)
                .faculty("CNTT").examFormat("MULTIPLE_CHOICE").build();
        assertEquals(1L, SubjectPolicy.resolveResponsibleV23FacultyId(ordinary));
        assertEquals(1L, SubjectPolicy.resolveResponsibleSolverFacultyId(ordinary));
        Invigilator it = Invigilator.builder().id(1L).facultyId(1L).build();
        Invigilator english = Invigilator.builder().id(2L).facultyId(5L).build();
        assertTrue(SubjectPolicy.matchesResponsibleFaculty(ordinary, it));
        assertFalse(SubjectPolicy.matchesResponsibleFaculty(ordinary, english));
        assertFalse(SubjectPolicy.matchesFacultyForSubject(ordinary, english, english));

        ordinary.setFaculty("Chung");
        assertFalse(SubjectPolicy.matchesResponsibleFaculty(ordinary, it));
        ordinary.setFaculty(null);
        assertFalse(SubjectPolicy.matchesResponsibleFaculty(ordinary, it));
        ordinary.setFaculty("Khoa không tồn tại");
        assertNull(SubjectPolicy.resolveResponsibleSolverFacultyId(ordinary));
        ordinary.setSubjectName("Tiếng Anh 1");
        assertEquals(5L, SubjectPolicy.resolveResponsibleV23FacultyId(ordinary));
        assertTrue(SubjectPolicy.matchesResponsibleFaculty(ordinary, english));
        ordinary.setSubjectName("Toán cao cấp");
        assertEquals(4L, SubjectPolicy.resolveResponsibleSolverFacultyId(ordinary));
    }

    @Test
    void malformedNumericCatalogIdCannotAliasAValidFaculty() {
        assertNull(SubjectPolicy.toSolverFacultyId(4294967297L));
        assertNull(SubjectPolicy.toSolverFacultyId(Long.MAX_VALUE));
        assertNull(SubjectPolicy.toSolverFacultyId(0L));
        assertNull(SubjectPolicy.resolveV23FacultyIdFromText("4294967297"));
        assertNull(SubjectPolicy.resolveV23FacultyIdFromText("9223372036854775808"));
        Subject ordinary = Subject.builder().subjectName("General synthetic").faculty("CNTT").isGeneral(true).build();
        assertFalse(SubjectPolicy.matchesResponsibleFaculty(ordinary,
                Invigilator.builder().id(99L).facultyId(4294967297L).build()));
    }

}
