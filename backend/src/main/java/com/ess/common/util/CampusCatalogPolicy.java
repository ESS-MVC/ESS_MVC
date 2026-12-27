package com.ess.common.util;

import com.ess.common.enums.RoomType;
import java.util.Objects;
import java.util.Set;

/** Campus catalog write rules. Historical metadata may remain unchanged. */
public final class CampusCatalogPolicy {
    private static final Set<String> ROOM_TYPES = Set.of("LAB", "STANDARD", "COMPUTER_ROOM");
    private static final Set<String> SUBJECT_REQUIREMENTS = Set.of("NONE", "LAB", "COMPUTER_ROOM");
    private static final Set<String> WRITTEN_FORMATS = Set.of("ESSAY", "MULTIPLE_CHOICE");
    public static final String ROOM_TYPE_ERROR = "Chỉ hỗ trợ phòng LAB, STANDARD và COMPUTER_ROOM cho dữ liệu mới.";
    public static final String SUBJECT_ROOM_ERROR = "Yêu cầu phòng không phù hợp. Thi thực hành hoặc vấn đáp bắt buộc sử dụng LAB; dữ liệu mới không dùng loại phòng cũ.";

    private CampusCatalogPolicy() {}

    public static boolean validNewRoomType(RoomType type) {
        return type != null && validNewRoomType(type.name());
    }

    public static boolean validNewRoomType(String type) {
        return type != null && ROOM_TYPES.contains(type);
    }

    public static boolean validRoomTypeChange(String existing, String proposed) {
        return validNewRoomType(proposed) || (RoomType.isCanonical(existing) && Objects.equals(existing, proposed));
    }

    /** Both values must already have been normalized by the subject service. */
    public static boolean validSubjectRoomPair(String examFormat, String requirement) {
        if (examFormat == null || requirement == null || !SUBJECT_REQUIREMENTS.contains(requirement)) return false;
        if ("COMPUTER_PRACTICE".equals(examFormat) || "ORAL".equals(examFormat)) return "LAB".equals(requirement);
        return WRITTEN_FORMATS.contains(examFormat);
    }

    public static boolean unchangedSubjectRoomPair(
            String oldFormat, String oldRequirement, String newFormat, String newRequirement) {
        return Objects.equals(oldFormat, newFormat) && Objects.equals(oldRequirement, newRequirement);
    }
}
