package com.ess.modules.constraint.service;

import com.ess.common.enums.RoomType;
import com.ess.modules.room.entity.Room;
import com.ess.modules.lecturer.service.SubjectPolicy;
import com.ess.modules.student.entity.Subject;

import java.util.Locale;
import java.util.Set;

/** HC-08 room eligibility shared by solver placement, preflight and validation. */
public final class ExamRoomPolicy {

    public enum RoomNeed { ANY, LAB, PRACTICAL_LAB, COMPUTER_ROOM, SPECIAL, DRAWING, CONFLICTING }

    private static final Set<String> PRACTICAL_FORMATS = Set.of("COMPUTER_PRACTICE", "PRACTICAL", "LAB");
    private static final Set<String> LAB_TYPES = Set.of("LAB", "COMPUTER_ROOM");
    private static final Set<String> SPECIAL_TYPES = Set.of("LAB", "COMPUTER_ROOM", "SPECIAL_ROOM", "AUDITORIUM");

    private ExamRoomPolicy() {
    }

    public static RoomNeed roomNeed(Subject subject) {
        if (subject == null) return RoomNeed.CONFLICTING;

        String requirement = canonical(subject.getSpecialRoomRequirement());
        if (requirement.isEmpty()) requirement = "NONE";
        // Format is authoritative, including recognised legacy practice/oral aliases.
        // Legacy NONE has no conflicting explicit room requirement; still requires LAB.
        if (SubjectPolicy.isPracticalOrOral(subject)) {
            return "LAB".equals(requirement) || "NONE".equals(requirement)
                    ? RoomNeed.PRACTICAL_LAB : RoomNeed.CONFLICTING;
        }
        return switch (requirement) {
            case "NONE" -> RoomNeed.ANY;
            case "LAB" -> RoomNeed.LAB;
            case "COMPUTER_ROOM" -> RoomNeed.COMPUTER_ROOM;
            // Old records may be displayed/exported; they cannot enter new plans
            // with a prohibited or ambiguous room requirement.
            default -> RoomNeed.CONFLICTING;
        };
    }

    public static boolean hasConflictingDrawingRequirement(String format, String roomRequirement) {
        return RoomType.DRAWING.name().equals(canonical(roomRequirement)) && requiresComputerFormat(canonical(format));
    }

    private static boolean requiresComputerFormat(String format) {
        return PRACTICAL_FORMATS.contains(format) || format.contains("COMPUTER_PRACTICE");
    }

    public static boolean isLabRoom(Room room) {
        return room != null && LAB_TYPES.contains(canonical(room.getRoomType()));
    }

    public static boolean isDrawingRoom(Room room) {
        return room != null && RoomType.DRAWING.name().equals(canonical(room.getRoomType()));
    }

    public static boolean isSpecialRoom(Room room) {
        return room != null && SPECIAL_TYPES.contains(canonical(room.getRoomType()));
    }

    public static boolean roomMatches(RoomNeed need, Room room) {
        if (room == null) return false;
        String type = canonical(room.getRoomType());
        if (!Set.of("STANDARD", "LAB", "COMPUTER_ROOM").contains(type)) return false;
        return switch (need) {
            case ANY -> true;
            case LAB, PRACTICAL_LAB -> "LAB".equals(type);
            case COMPUTER_ROOM -> "COMPUTER_ROOM".equals(type);
            case SPECIAL, DRAWING, CONFLICTING -> false;
        };
    }

    /** Soft room priority only; eligibility remains the hard roomMatches predicate. */
    public static int roomPreference(Subject subject, Room room) {
        if (subject == null || room == null) return 1;
        String format = SubjectPolicy.parseExamFormat(subject.getExamFormat());
        String type = canonical(room.getRoomType());
        if ("MULTIPLE_CHOICE".equals(format)) return "COMPUTER_ROOM".equals(type) ? 0 : 1;
        if ("ESSAY".equals(format)) return "STANDARD".equals(type) || "THEORY".equals(type) ? 0 : 1;
        if (SubjectPolicy.isPracticalOrOral(subject)) return "LAB".equals(type) ? 0 : 1;
        return 1;
    }

    private static String canonical(String value) {
        return value == null ? "" : value.strip().toUpperCase(Locale.ROOT);
    }
}
