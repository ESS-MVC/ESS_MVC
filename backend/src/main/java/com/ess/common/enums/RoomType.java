package com.ess.common.enums;

public enum RoomType {
    STANDARD,
    LAB,
    AUDITORIUM,
    COMPUTER_ROOM,
    DRAWING;

    /** Canonical, persisted room values are the same values exposed by the room API. */
    public static boolean isCanonical(String value) {
        if (value == null) return false;
        return java.util.Arrays.stream(values()).anyMatch(type -> type.name().equals(value));
    }
}
