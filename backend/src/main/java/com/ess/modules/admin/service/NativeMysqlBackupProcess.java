package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.TimeUnit;

/** Observes launch, timeout, exit and termination without deciding whether data is safe to serve. */
@Slf4j
@Component
final class NativeMysqlBackupProcess implements MysqlBackupProcess {
    @Override
    public boolean dump(ProcessBuilder builder, File targetFile) {
        return dump(builder, targetFile, ProcessBuilder::start);
    }

    boolean dump(ProcessBuilder builder, File targetFile, Starter starter) {
        try {
            Process process = starter.start(builder);
            java.util.concurrent.CompletableFuture<String> stderrFuture = java.util.concurrent.CompletableFuture
                    .supplyAsync(() -> {
                        try (InputStream err = process.getErrorStream()) {
                            return new String(err.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                        } catch (IOException ex) {
                            return "";
                        }
                    });
            boolean finished = process.waitFor(30, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                log.error("mysqldump bị timeout sau 30 giây");
                return false;
            }
            String stderrOutput = "";
            try {
                stderrOutput = stderrFuture.get(5, TimeUnit.SECONDS);
            } catch (Exception ignored) {
            }
            int exitCode = process.exitValue();
            if (exitCode != 0 && stderrOutput != null && !stderrOutput.isBlank()) {
                log.error("mysqldump thất bại (exit={}): {}", exitCode, stderrOutput.trim());
            }
            return exitCode == 0 && targetFile.length() > 0;
        } catch (Exception e) {
            log.debug("mysqldump không khả dụng trong môi trường hiện tại, chuyển sang snapshot SQL chuẩn: {}",
                    e.getMessage());
            return false;
        }
    }

    @Override
    public void restore(ProcessBuilder builder, Starter starter) {
        Process process = null;
        try {
            process = starter.start(builder);
            if (!process.waitFor(120, TimeUnit.SECONDS)) {
                if (!confirmRestoreProcessStopped(process)) {
                    throw new RestoreProcessUnconfirmed("Chưa xác nhận tiến trình khôi phục đã dừng. Hệ thống vẫn bảo trì.");
                }
                throw new BusinessException("Quá thời gian chờ (timeout) khi khôi phục CSDL.");
            }
            int exitCode = process.exitValue();
            if (exitCode != 0) {
                log.error("mysql restore thất bại (exit={})", exitCode);
                throw new BusinessException("Thực thi file SQL khôi phục thất bại (mã thoát " + exitCode + ").");
            }
        } catch (InterruptedException interrupted) {
            if (process != null) confirmRestoreProcessStopped(process);
            Thread.currentThread().interrupt();
            throw new RestoreProcessUnconfirmed("Quy trình khôi phục bị gián đoạn và chưa xác nhận hoàn tất. Hệ thống vẫn bảo trì.");
        } catch (RestoreProcessUnconfirmed uncertain) {
            throw uncertain;
        } catch (RuntimeException failure) {
            if (process != null && !confirmRestoreProcessStopped(process)) {
                throw new RestoreProcessUnconfirmed("Chưa xác nhận tiến trình khôi phục đã dừng. Hệ thống vẫn bảo trì.");
            }
            if (failure instanceof BusinessException businessException) throw businessException;
            throw new BusinessException("Không xác nhận được kết quả công cụ mysql.");
        } catch (IOException failure) {
            throw new BusinessException("Không thể khởi chạy công cụ mysql để áp dụng bản sao lưu.");
        }
    }

    private boolean confirmRestoreProcessStopped(Process process) {
        try {
            if (!process.isAlive()) return true;
            process.destroyForcibly();
            return process.waitFor(5, TimeUnit.SECONDS) && !process.isAlive();
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (RuntimeException failure) {
            return false;
        }
    }

}
