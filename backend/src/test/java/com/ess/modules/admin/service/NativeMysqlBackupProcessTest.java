
package com.ess.modules.admin.service;

import com.ess.common.exception.BusinessException;
import com.ess.modules.admin.service.MysqlBackupProcess.RestoreProcessUnconfirmed;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class NativeMysqlBackupProcessTest {
    @TempDir Path scratch;
    private final MysqlBackupProcess driver = new NativeMysqlBackupProcess();
    private final ProcessBuilder builder = new ProcessBuilder("not-executed-fixture");

    @Test
    void completedRestoreDoesNotRunTerminationPath() throws Exception {
        Process process = mock(Process.class);
        when(process.waitFor(120, TimeUnit.SECONDS)).thenReturn(true);

        assertDoesNotThrow(() -> driver.restore(builder, prepared -> {
            assertSame(builder, prepared);
            return process;
        }));

        verify(process).exitValue();
        verify(process, never()).destroyForcibly();
    }

    @Test
    void stoppedNonzeroRestoreIsNotAnUnconfirmedOutcome() throws Exception {
        Process process = mock(Process.class);
        when(process.waitFor(120, TimeUnit.SECONDS)).thenReturn(true);
        when(process.exitValue()).thenReturn(98);
        when(process.isAlive()).thenReturn(false);

        var failure = assertThrowsExactly(BusinessException.class, () -> driver.restore(builder, ignored -> process));
        assertTrue(failure.getMessage().contains("(mã thoát 98)"));
        verify(process, never()).destroyForcibly();
    }

    @Test
    void timedOutRestoreDistinguishesConfirmedStopFromUncertainStop() throws Exception {
        Process stopped = mock(Process.class);
        when(stopped.isAlive()).thenReturn(true, false);
        when(stopped.waitFor(5, TimeUnit.SECONDS)).thenReturn(true);
        var retryable = assertThrowsExactly(BusinessException.class, () -> driver.restore(builder, ignored -> stopped));
        assertTrue(retryable.getMessage().contains("timeout"));
        verify(stopped).destroyForcibly();
        verify(stopped).waitFor(5, TimeUnit.SECONDS);

        Process live = mock(Process.class);
        when(live.isAlive()).thenReturn(true);
        var uncertain = assertThrowsExactly(RestoreProcessUnconfirmed.class, () -> driver.restore(builder, ignored -> live));
        assertTrue(uncertain.getMessage().contains("vẫn bảo trì"));
        verify(live).destroyForcibly();
        verify(live).waitFor(5, TimeUnit.SECONDS);
        verify(live, never()).exitValue();
    }

    @Test
    void interruptRemainsVisibleToCoordinatorAndAttemptsToStopTheChild() throws Exception {
        Process process = mock(Process.class);
        when(process.waitFor(120, TimeUnit.SECONDS)).thenThrow(new InterruptedException("test fixture"));
        when(process.isAlive()).thenReturn(true);
        try {
            assertThrowsExactly(RestoreProcessUnconfirmed.class, () -> driver.restore(builder, ignored -> process));
            assertTrue(Thread.currentThread().isInterrupted());
            verify(process).destroyForcibly();
        } finally {
            Thread.interrupted(); // Keep the JUnit worker usable.
        }
    }

    @Test
    void launchErrorDoesNotLeakTheChildDiagnostic() {
        var failure = assertThrowsExactly(BusinessException.class,
                () -> driver.restore(builder, ignored -> { throw new IOException("private diagnostic fixture"); }));
        assertTrue(failure.getMessage().contains("Không thể khởi chạy"));
        assertFalse(failure.getMessage().contains("private diagnostic fixture"));
    }

    @Test
    void dumpRequiresACompletedNonemptyFile() throws Exception {
        var nativeDriver = (NativeMysqlBackupProcess) driver;
        var output = Files.createFile(scratch.resolve("native-dump.sql"));
        Process success = mock(Process.class);
        when(success.waitFor(30, TimeUnit.SECONDS)).thenReturn(true);
        when(success.getErrorStream()).thenAnswer(ignored -> new ByteArrayInputStream(new byte[0]));

        assertFalse(nativeDriver.dump(builder, output.toFile(), ignored -> success));
        Files.writeString(output, "synthetic dump fixture");
        assertTrue(nativeDriver.dump(builder, output.toFile(), ignored -> success));
        verify(success, never()).destroyForcibly();

        Process timeout = mock(Process.class);
        when(timeout.getErrorStream()).thenReturn(new ByteArrayInputStream(new byte[0]));
        assertFalse(nativeDriver.dump(builder, output.toFile(), ignored -> timeout));
        verify(timeout).destroyForcibly();
        verify(timeout, never()).exitValue();
    }
}