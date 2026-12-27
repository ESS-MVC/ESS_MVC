package com.ess.modules.schedule.dto;

/** Locked drag read model: full peer roster row, excluding names until a conflict requires them. */
public record DragPeerRegistrationRow(Long sessionId, Long registrationId, String mssv) {}
