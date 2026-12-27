package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;

import java.io.File;
import java.io.IOException;

/** Runs a fully configured MySQL child; the coordinator owns verification, recovery and maintenance. */
interface MysqlBackupProcess {
    boolean dump(ProcessBuilder builder, File targetFile);

    void restore(ProcessBuilder builder, Starter starter);

    @FunctionalInterface
    interface Starter {
        Process start(ProcessBuilder builder) throws IOException;
    }

    /** The coordinator must not start a competing import when the first child's outcome is uncertain. */
    final class RestoreProcessUnconfirmed extends BusinessException {
        RestoreProcessUnconfirmed(String message) {
            super(message);
        }
    }
}
