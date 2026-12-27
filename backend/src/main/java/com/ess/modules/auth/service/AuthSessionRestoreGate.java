package com.ess.modules.auth.service;

import com.ess.common.exception.BusinessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/** Coordinates issuance with restoration within this application instance only. */
@Component
public class AuthSessionRestoreGate {
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock(true);
    private boolean recoveryRequired;

    interface IssuancePermit extends AutoCloseable {
        @Override
        void close();
    }

    public interface RestorePermit extends AutoCloseable {
        void finish(boolean databaseVerified);
        @Override
        void close();
    }

    IssuancePermit enterIssuance() {
        var read = lock.readLock();
        try {
            if (!read.tryLock(0, TimeUnit.MILLISECONDS)) {
                throw temporarilyUnavailable();
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw temporarilyUnavailable();
        }
        if (recoveryRequired) {
            read.unlock();
            throw temporarilyUnavailable();
        }
        return read::unlock;
    }

    RestorePermit pauseForRestore() {
        var write = lock.writeLock();
        write.lock();
        recoveryRequired = true;
        return new RestorePermit() {
            @Override
            public void finish(boolean databaseVerified) {
                recoveryRequired = !databaseVerified;
            }

            @Override
            public void close() {
                write.unlock();
            }
        };
    }

    private static BusinessException temporarilyUnavailable() {
        return new BusinessException(HttpStatus.SERVICE_UNAVAILABLE.value(),
                "Không thể cấp phiên đăng nhập khi hệ thống đang bảo trì hoặc chưa xác minh dữ liệu.");
    }
}

