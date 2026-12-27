package com.ess.modules.admin.dto;

public record AuditDiffPayload(String beforeStateJson, String afterStateJson) {
}
