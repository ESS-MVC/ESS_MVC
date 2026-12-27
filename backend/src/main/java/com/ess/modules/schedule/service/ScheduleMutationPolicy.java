package com.ess.modules.schedule.service;

/** Shares the status read-only boundary without conflating drag with pre-publication seating. */
final class ScheduleMutationPolicy {
    private ScheduleMutationPolicy() {}

    static boolean blocksSeating(String status, boolean locked) {
        return locked || "PUBLISHED".equalsIgnoreCase(status)
                || "PENDING_APPROVAL".equalsIgnoreCase(status) || "PENDING".equalsIgnoreCase(status);
    }

    static boolean blocksDrag(String status, boolean locked) {
        return blocksSeating(status, locked) || "APPROVED".equalsIgnoreCase(status);
    }
}
