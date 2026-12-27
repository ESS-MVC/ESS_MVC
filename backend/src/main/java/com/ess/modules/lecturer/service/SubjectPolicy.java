package com.ess.modules.lecturer.service;

import com.ess.modules.lecturer.entity.Invigilator;
import com.ess.modules.schedule.entity.ExamSession;
import com.ess.modules.student.entity.Subject;

import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Quy tắc dùng chung cho HC-06/HC-07 và hình thức thi (ESS-54):
 * - Chuẩn hóa ánh xạ Khoa V23 (1 CNTT, 2 TOAN, 3 KTKT, 4 KT, 5 NN) sang ID Solver.
 * - Nhận diện môn Thực hành/Vấn đáp gồm cả COMPUTER_PRACTICE.
 * - Xác định Khoa phụ trách môn, kể cả ngoại lệ đại cương "Tiếng Anh 1" và "Toán cao cấp".
 */
public final class SubjectPolicy {

    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern REMOVE_VA = Pattern.compile("(^|\\s)va(?=\\s|$)");
    private static final Pattern FACULTY_PREFIX = Pattern.compile("^khoa ");
    private static final Pattern DIGITS = Pattern.compile("\\d+");

    private SubjectPolicy() {
    }

    private static final Set<String> EXPLICIT_WRITTEN_FORMATS = Set.of(
            "ESSAY", "TU LUAN", "TỰ LUẬN", "MULTIPLE_CHOICE", "MULTIPLE CHOICE", "TRAC NGHIEM", "TRẮC NGHIỆM");
    private static final Set<String> THEORETICAL_FORMATS = Set.of("THEORY", "LY THUYET", "LÝ THUYẾT");

    public static boolean isWrittenExamFormat(String rawFormat) {
        String format = rawFormat == null ? "" : rawFormat.trim().toUpperCase(Locale.ROOT);
        return THEORETICAL_FORMATS.contains(format) || EXPLICIT_WRITTEN_FORMATS.contains(format);
    }

    public static boolean isPracticalOrOral(Subject subject) {
        if (subject == null) {
            return false;
        }
        if (subject.getExamFormat() != null) {
            String format = subject.getExamFormat().trim().toUpperCase(Locale.ROOT);
            // An explicit written format is authoritative. THEORY is the legacy V3 default:
            // keep name fallback for historical subjects actually marked “Thực hành”/“Vấn đáp”.
            if (EXPLICIT_WRITTEN_FORMATS.contains(format)) {
                return false;
            }
            String foldedFormat = fold(subject.getExamFormat());
            if (Set.of("PRACTICE", "PRACTICAL", "ORAL", "LAB", "COMPUTER_PRACTICE").contains(format)
                    || format.contains("COMPUTER_PRACTICE")
                    || format.contains("PRACTICAL")
                    || format.contains("ORAL")
                    || foldedFormat.contains("thuc hanh")
                    || foldedFormat.contains("van dap")) {
                return true;
            }
        }
        String name = fold(subject.getSubjectName());
        return name.contains("thuc hanh") || name.contains("van dap");
    }

    /** Chuẩn hóa hình thức thi theo một quy tắc dùng chung cho nhập liệu, kiểm tra và ma trận. */
    public static String parseExamFormat(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT);
        if (upper.equals("THEORY") || upper.equals("LÝ THUYẾT") || upper.equals("LY THUYET")) {
            return "THEORY";
        }
        if (isComputerPracticeFormat(upper) || upper.contains("MÁY TÍNH") || upper.contains("THỰC HÀNH")) {
            return "COMPUTER_PRACTICE";
        }
        if (isOralFormat(upper) || upper.contains("VẤN ĐÁP") || upper.equals("VAN DAP")) {
            return "ORAL";
        }
        if (upper.equals("ESSAY") || upper.equals("TỰ LUẬN") || upper.equals("TU LUAN")) {
            return "ESSAY";
        }
        if (upper.equals("MULTIPLE_CHOICE") || upper.equals("MULTIPLE CHOICE")
                || fold(raw).equals("trac nghiem")) {
            return "MULTIPLE_CHOICE";
        }
        return null;
    }

    /** Nhãn hiển thị hình thức thi thống nhất giữa màn hình sinh viên, PDF và nhập liệu. */
    public static String displayExamFormat(String format) {
        if (format == null || format.isBlank()) {
            return "Tự luận / Lý thuyết";
        }
        String upper = format.trim().toUpperCase(Locale.ROOT);
        return switch (upper) {
            case "COMPUTER_PRACTICE" -> "Thực hành máy tính";
            case "LAB", "PRACTICE" -> "Thực hành / Phòng máy";
            case "ORAL" -> "Vấn đáp";
            case "MULTIPLE_CHOICE" -> "Trắc nghiệm";
            case "ESSAY" -> "Tự luận";
            default -> "Tự luận / Lý thuyết";
        };
    }

    public static boolean isComputerPracticeFormat(String examFormat) {
        if (examFormat == null) {
            return false;
        }
        String format = examFormat.trim().toUpperCase(Locale.ROOT);
        return "COMPUTER_PRACTICE".equals(format) || format.contains("COMPUTER_PRACTICE");
    }

    public static boolean isOralFormat(String examFormat) {
        if (examFormat == null) {
            return false;
        }
        String format = examFormat.trim().toUpperCase(Locale.ROOT);
        return "ORAL".equals(format) || "VAN DAP".equals(format) || "VẤN ĐÁP".equals(format);
    }

    public static boolean isLabRoomType(String roomType) {
        if (roomType == null) {
            return false;
        }
        String type = roomType.trim().toUpperCase(Locale.ROOT);
        return "LAB".equals(type) || "COMPUTER_ROOM".equals(type);
    }

    public static boolean requiresComputerLab(Subject subject) {
        if (subject == null) {
            return false;
        }
        return isComputerPracticeFormat(subject.getExamFormat())
                || isLabRoomType(subject.getSpecialRoomRequirement());
    }

    public static boolean requiresGeneralSpecialRoom(Subject subject) {
        if (subject == null || requiresComputerLab(subject)) {
            return false;
        }
        String special = subject.getSpecialRoomRequirement() == null
                ? "NONE"
                : subject.getSpecialRoomRequirement().trim().toUpperCase(Locale.ROOT);
        return "SPECIAL_ROOM".equals(special);
    }

    /** Khối thi có yêu cầu giảng viên cùng Bộ môn chuyên ngành (HC-07). */
    public static boolean requiresDepartmentProctors(Subject subject) {
        if (subject == null) {
            return false;
        }
        return isComputerPracticeFormat(subject.getExamFormat())
                || isOralFormat(subject.getExamFormat());
    }

    /**
     * Kiểm tra một cặp giám thị có thỏa HC-06/HC-07 cho môn hay không.
     * Dùng chung cho Solver khi chọn cặp và Validator khi kiểm tra lại lịch.
     */
    public static boolean matchesPair(Subject subject, Invigilator first, Invigilator second) {
        return matchesPairFaculty(subject, first, second) && matchesPairLegacyDepartment(subject, first, second);
    }

    public static boolean matchesPairFaculty(Subject subject, Invigilator first, Invigilator second) {
        if (subject == null) {
            return true;
        }
        Long expectedFacultyId = resolveResponsibleSolverFacultyId(subject);
        Long firstFacultyId = first != null ? toSolverFacultyId(first.getFacultyId()) : null;
        Long secondFacultyId = second != null ? toSolverFacultyId(second.getFacultyId()) : null;
        if (expectedFacultyId != null) {
            // HC-06: both proctors need an actual verified faculty where the subject owner is known.
            return Objects.equals(firstFacultyId, expectedFacultyId)
                    && Objects.equals(secondFacultyId, expectedFacultyId);
        }
        if (subject.isGeneral() || isPracticalOrOral(subject)) {
            return true; // Unchanged legacy behavior when the subject's faculty cannot be determined.
        }
        return firstFacultyId == null || secondFacultyId == null || Objects.equals(firstFacultyId, secondFacultyId);
    }

    /** Equality between assigned proctors only. This does not verify the subject's responsible department. */
    public static boolean matchesPairLegacyDepartment(Subject subject, Invigilator first, Invigilator second) {
        if (!isPracticalOrOral(subject)) {
            return true;
        }
        Long firstDepartment = first != null ? first.getDepartmentId() : null;
        Long secondDepartment = second != null ? second.getDepartmentId() : null;
        return Objects.equals(firstDepartment, secondDepartment);
    }

    /**
     * Strict HC-07 agreement for callers with a catalog-supplied subject department.
     * An absent department is not authoritative; do not derive it from either proctor.
     */
    public static boolean matchesResponsibleDepartmentPair(
            Long responsibleDepartmentId, Invigilator first, Invigilator second) {
        return responsibleDepartmentId != null && first != null && second != null
                && Objects.equals(responsibleDepartmentId, first.getDepartmentId())
                && Objects.equals(responsibleDepartmentId, second.getDepartmentId());
    }

    /**
     * Quy đổi mã Khoa theo danh mục V23 (faculties.id) sang mã Khoa mà Solver/HC-06 đang dùng:
     * CNTT 1→1, Toán 2→4, Kinh tế 3→2, Kỹ thuật 4→5, Ngoại ngữ 5→3.
     * Các ID mở rộng (6 = Lý luận/Luật/KHXH, 7 = Vật lý/Sư phạm/Giáo dục/Hóa/Sinh) giữ nguyên;
     * không dùng 4 cho nhóm Vật lý/Sư phạm để tránh va chạm với Toán V23 2 -> Solver 4.
     */
    public static Long toSolverFacultyId(Long v23FacultyId) {
        if (v23FacultyId == null) {
            return null;
        }
        return switch (v23FacultyId.intValue()) {
            case 1 -> 1L;
            case 2 -> 4L;
            case 3 -> 2L;
            case 4 -> 5L;
            case 5 -> 3L;
            default -> v23FacultyId;
        };
    }

    /**
     * Phân giải mã/tên Khoa theo danh mục V23. Ưu tiên khớp chính xác mã hoặc tên trước,
     * sau đó mới dùng alias theo token; kiểm tra "kế toán/kinh tế" trước "toán" để tránh
     * "Kinh tế & Kế toán" bị nhận nhầm thành Khoa Toán.
     */
    public static Long resolveV23FacultyIdFromText(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String trimmed = raw.trim();
        if (DIGITS.matcher(trimmed).matches()) {
            long numeric = Long.parseLong(trimmed);
            return (numeric >= 1 && numeric <= 5) ? numeric : null;
        }

        String canonical = canonicalize(raw);
        String exactName = FACULTY_PREFIX.matcher(canonical).replaceFirst("");
        Set<String> tokens = tokens(canonical);

        // 1. Khớp chính xác mã V23.
        switch (canonical) {
            case "cntt" -> {
                return 1L;
            }
            case "toan", "tkt" -> {
                return 2L;
            }
            case "ktkt" -> {
                return 3L;
            }
            case "kt" -> {
                return 4L;
            }
            case "nn" -> {
                return 5L;
            }
            default -> {
            }
        }

        // 2. Khớp chính xác tên Khoa V23 (kể cả biến thể &/và và tiền tố "Khoa").
        switch (exactName) {
            case "cong nghe thong tin" -> {
                return 1L;
            }
            case "toan thong ke" -> {
                return 2L;
            }
            case "kinh te ke toan" -> {
                return 3L;
            }
            case "ky thuat" -> {
                return 4L;
            }
            case "ngoai ngu" -> {
                return 5L;
            }
            default -> {
            }
        }

        // 3. Alias an toàn theo token/cụm từ. Thứ tự ưu tiên: CNTT -> Kinh tế/Kế toán -> Ngoại ngữ
        // -> Kỹ thuật -> Toán, bảo đảm "kế toán" không bị nhận nhầm là "toán".
        if (tokens.contains("cntt") || containsAnyPhrase(canonical,
                "cong nghe thong tin", "khoa hoc may tinh", "ky thuat phan mem",
                "mang may tinh", "tin hoc")) {
            return 1L;
        }
        if (tokens.contains("ktkt") || containsAnyPhrase(canonical,
                "kinh te", "ke toan", "tai chinh", "ngan hang",
                "quan tri", "kinh doanh", "thuong mai", "du lich")) {
            return 3L;
        }
        if (tokens.contains("nn") || containsAnyPhrase(canonical,
                "ngoai ngu", "tieng anh", "tieng nhat", "tieng trung", "tieng han",
                "su pham anh")) {
            return 5L;
        }
        if (tokens.contains("kt")) {
            return 4L;
        }
        if (containsAnyPhrase(canonical,
                "ky thuat", "cong nghe", "dien", "co khi", "xay dung", "tu dong")) {
            return 4L;
        }
        if (tokens.contains("toan") || containsAnyPhrase(canonical,
                "toan thong ke", "thong ke")) {
            return 2L;
        }
        return null;
    }

    /**
     * Phân giải chuỗi Khoa của môn học sang ID Khoa theo hệ Solver,
     * giữ tương thích các Khoa mở rộng ngoài danh mục V23.
     */
    public static Long resolveSubjectSolverFacultyId(String subjectFaculty) {
        if (subjectFaculty == null || subjectFaculty.isBlank()) {
            return null;
        }
        String canonical = canonicalize(subjectFaculty);

        // Khoa mở rộng Lý luận chính trị/Luật/KHXH = 6 (ưu tiên trước để không bị alias khác nuốt).
        if (containsAnyPhrase(canonical,
                "ly luan chinh tri", "chinh tri", "triet hoc", "triet", "luat",
                "khoa hoc xa hoi", "nhan van", "van hoc", "lich su", "dia ly")
                || exactNameMatches(canonical, "su", "dia", "khoa su", "khoa dia")) {
            return 6L;
        }

        // "Sư phạm Anh" thuộc Ngoại ngữ, không xếp vào nhóm Sư phạm mở rộng.
        if (containsAnyPhrase(canonical, "su pham anh")) {
            return 3L;
        }

        // Khoa mở rộng Vật lý/Sư phạm/Giáo dục/Hóa/Sinh = 7 (ưu tiên trước alias Kỹ thuật/Công nghệ).
        // ID 4 đã dành cho Toán V23 2 -> Solver 4; dùng 7 để tránh va chạm.
        if (containsAnyPhrase(canonical,
                "su pham", "giao duc", "vat ly", "hoa", "sinh")) {
            return 7L;
        }

        Long v23 = resolveV23FacultyIdFromText(subjectFaculty);
        if (v23 != null) {
            return toSolverFacultyId(v23);
        }

        if (containsAnyPhrase(canonical,
                "ky thuat", "cong nghe", "dien", "co khi", "xay dung", "tu dong")) {
            return 5L;
        }
        return null;
    }

    /**
     * Khoa phụ trách môn theo V23. Môn đại cương không giới hạn Khoa, trừ 2 ngoại lệ SRS:
     * "Tiếng Anh 1" → Ngoại ngữ (5) và "Toán cao cấp" → Toán & Thống kê (2).
     */
    public static Long resolveResponsibleV23FacultyId(Subject subject) {
        if (subject == null) {
            return null;
        }
        String name = canonicalize(subject.getSubjectName());
        if (containsAnyPhrase(name, "tieng anh 1")) {
            return 5L;
        }
        if (containsAnyPhrase(name, "toan cao cap")) {
            return 2L;
        }
        if (subject.isGeneral()) {
            return null;
        }
        return resolveV23FacultyIdFromText(subject.getFaculty());
    }

    /**
     * Khoa phụ trách môn theo hệ Solver (dùng cho HC-06/HC-07).
     */
    public static Long resolveResponsibleSolverFacultyId(Subject subject) {
        if (subject == null) {
            return null;
        }
        String name = canonicalize(subject.getSubjectName());
        if (containsAnyPhrase(name, "tieng anh 1")) {
            return 3L; // Ngoại ngữ V23 5 → Solver 3
        }
        if (containsAnyPhrase(name, "toan cao cap")) {
            return 4L; // Toán V23 2 → Solver 4
        }
        if (subject.isGeneral()) {
            return null;
        }
        return resolveSubjectSolverFacultyId(subject.getFaculty());
    }

    public static boolean isRequiredFacultyUnverified(Subject subject, Invigilator invigilator) {
        return resolveResponsibleSolverFacultyId(subject) != null
                && (invigilator == null || invigilator.getFacultyId() == null);
    }

    public static boolean matchesResponsibleFaculty(Subject subject, Invigilator invigilator) {
        Long expected = resolveResponsibleSolverFacultyId(subject);
        if (expected == null) {
            return true;
        }
        if (invigilator == null) {
            return false;
        }
        return Objects.equals(toSolverFacultyId(invigilator.getFacultyId()), expected);
    }

    /**
     * Kiểm tra Khoa của giảng viên thay thế theo HC-06.
     * Ưu tiên Khoa phụ trách được suy ra từ môn học; nếu môn chuyên ngành thiếu dữ liệu Khoa
     * thì quy về Khoa của giảng viên gốc để không nới lỏng điều kiện.
     */
    public static boolean matchesFacultyForSubject(Subject subject, Invigilator candidate, Invigilator fallbackOriginal) {
        if (subject == null) {
            return true;
        }
        Long expected = resolveResponsibleSolverFacultyId(subject);
        if (expected != null) {
            return matchesResponsibleFaculty(subject, candidate);
        }
        if (subject.isGeneral()) {
            return true;
        }
        if (candidate == null) {
            return false;
        }
        if (fallbackOriginal == null || fallbackOriginal.getFacultyId() == null) {
            return true;
        }
        return Objects.equals(
                toSolverFacultyId(fallbackOriginal.getFacultyId()),
                toSolverFacultyId(candidate.getFacultyId()));
    }

    /**
     * Bộ môn tham chiếu cho HC-07 khi thay thế một giảng viên trong ca thi:
     * ưu tiên giảng viên còn lại trong ca, sau đó mới tới giảng viên đang rút.
     */
    public static Long resolveReferenceDepartment(
            ExamSession session,
            Long leavingInvigilatorId,
            Invigilator fallbackLeaving
    ) {
        if (session != null && session.getInvigilators() != null) {
            for (Invigilator invigilator : session.getInvigilators()) {
                if (invigilator == null) {
                    continue;
                }
                if (Objects.equals(invigilator.getId(), leavingInvigilatorId)) {
                    continue;
                }
                if (invigilator.getDepartmentId() != null) {
                    return invigilator.getDepartmentId();
                }
            }
        }
        return fallbackLeaving != null ? fallbackLeaving.getDepartmentId() : null;
    }

    public static boolean matchesPracticalDepartment(
            Subject subject,
            Invigilator candidate,
            Long referenceDepartmentId
    ) {
        if (!isPracticalOrOral(subject)) {
            return true;
        }
        if (referenceDepartmentId == null) {
            return true;
        }
        return candidate != null && Objects.equals(referenceDepartmentId, candidate.getDepartmentId());
    }

    /** Chuẩn hóa bỏ dấu tiếng Việt, hạ chữ thường và gộp khoảng trắng. */
    static String fold(String value) {
        if (value == null) {
            return "";
        }
        String normalized = MARKS.matcher(Normalizer.normalize(value.trim().toLowerCase(Locale.ROOT), Normalizer.Form.NFD))
                .replaceAll("")
                .replace('đ', 'd');
        return WHITESPACE.matcher(normalized).replaceAll(" ").trim();
    }

    private static String canonicalize(String raw) {
        // ASCII lower-case token sequences without the "va" conjunction are already canonical.
        // Every other value goes through exactly the same Unicode normalization as before.
        if (isCanonicalAscii(raw)) {
            return raw;
        }
        String folded = fold(raw).replace("&", " va ");
        StringBuilder sb = new StringBuilder();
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
        String normalized = sb.toString().trim();
        // "và" là liên từ nối, bỏ để "Toán & Thống kê" và "Toán và Thống kê" cùng khóa.
        return WHITESPACE.matcher(REMOVE_VA.matcher(normalized).replaceAll(" "))
                .replaceAll(" ")
                .trim();
    }

    private static boolean isCanonicalAscii(String raw) {
        if (raw == null || raw.isEmpty()) {
            return false;
        }
        boolean atWordStart = true;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == ' ') {
                if (atWordStart) {
                    return false;
                }
                atWordStart = true;
            } else if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                if (atWordStart && c == 'v' && i + 1 < raw.length() && raw.charAt(i + 1) == 'a'
                        && (i + 2 == raw.length() || raw.charAt(i + 2) == ' ')) {
                    return false;
                }
                atWordStart = false;
            } else {
                return false;
            }
        }
        return !atWordStart;
    }

    private static Set<String> tokens(String canonical) {
        Set<String> result = new HashSet<>();
        for (String token : WHITESPACE.split(canonical)) {
            if (!token.isBlank()) {
                result.add(token);
            }
        }
        return result;
    }

    private static boolean exactNameMatches(String canonical, String... names) {
        for (String name : names) {
            if (canonical.equals(name)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAnyPhrase(String canonical, String... phrases) {
        String haystack = " " + canonical + " ";
        for (String phrase : phrases) {
            if (containsPhrase(haystack, phrase)) {
                return true;
            }
        }
        return false;
    }

    /** So khớp cụm từ theo ranh giới token để "toán" không khớp nhầm trong "kế toán". */
    private static boolean containsPhrase(String paddedCanonicalText, String phrase) {
        if (phrase == null || phrase.isBlank()) {
            return false;
        }
        String needle = canonicalize(phrase);
        if (needle.isEmpty()) {
            return false;
        }
        return paddedCanonicalText.contains(" " + needle + " ");
    }
}
