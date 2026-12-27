package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;

/** Safe, machine-readable classification; never expose raw paths or SQL diagnostics in MVC. */
public final class BackupEligibilityException extends BusinessException {
    public enum Reason { CHECKSUM, CATALOG, SCHEMA, FLYWAY, SESSION_DATA, FILE, CONFIRMATION, PASSWORD, MAINTENANCE }
    private final Reason reason;
    public BackupEligibilityException(int status, Reason reason,String message) {
        super(status,message);
        this.reason=reason;
    }
    public Reason getReason() { return reason; }
}
