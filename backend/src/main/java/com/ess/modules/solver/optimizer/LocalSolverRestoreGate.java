package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

/** Same-JVM exclusion of native database restore from solver work and public backups. */
@Component
public final class LocalSolverRestoreGate {
    private enum Operation { JOB, BACKUP, RESTORE }

    private int jobs;
    private int backups;
    private boolean restoreHeld;

    public synchronized Lease acquireJob() {
        if (restoreHeld) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể bắt đầu xếp lịch khi hệ thống đang khôi phục CSDL hoặc chờ phục hồi.");
        }
        jobs++;
        return new Lease(Operation.JOB);
    }

    public synchronized Lease acquireBackup() {
        if (restoreHeld) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể sao lưu CSDL khi đang khôi phục hoặc chờ xác minh phục hồi.");
        }
        backups++;
        return new Lease(Operation.BACKUP);
    }

    public synchronized Lease acquireRestore() {
        if (jobs != 0 || restoreHeld) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể khôi phục CSDL khi đang có tác vụ xếp lịch hoặc khôi phục. Vui lòng đợi hoàn tất.");
        }
        if (backups != 0) {
            throw new BusinessException(HttpStatus.CONFLICT.value(),
                    "Không thể khôi phục CSDL khi đang sao lưu. Vui lòng đợi hoàn tất.");
        }
        restoreHeld = true;
        return new Lease(Operation.RESTORE);
    }

    public final class Lease implements AutoCloseable {
        private final Operation operation;
        private boolean retainForRecovery;
        private boolean closed;

        private Lease(Operation operation) {
            this.operation = operation;
        }

        /** Unverified native writes remain fail-closed just like the maintenance recovery state. */
        public void retainForRecovery() {
            synchronized (LocalSolverRestoreGate.this) {
                if (operation != Operation.RESTORE || closed) {
                    throw new IllegalStateException("An open restore lease is required");
                }
                retainForRecovery = true;
            }
        }

        @Override
        public void close() {
            synchronized (LocalSolverRestoreGate.this) {
                if (closed) return;
                closed = true;
                switch (operation) {
                    case JOB -> jobs--;
                    case BACKUP -> backups--;
                    case RESTORE -> {
                        if (!retainForRecovery) restoreHeld = false;
                    }
                }
            }
        }
    }
}
