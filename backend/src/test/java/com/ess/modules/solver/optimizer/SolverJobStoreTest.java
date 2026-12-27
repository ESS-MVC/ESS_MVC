package com.ess.modules.solver.optimizer;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.startsWith;
import static org.mockito.Mockito.*;

class SolverJobStoreTest {
    @Test
    void uncertainReleaseAbortsPhysicalConnectionInsteadOfReturningLockedSessionToPool() throws Exception {
        DataSource pool = mock(DataSource.class);
        Connection connection = mock(Connection.class);
        when(pool.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);

        var key = mock(PreparedStatement.class);
        var acquire = mock(PreparedStatement.class);
        var check = mock(PreparedStatement.class);
        var insert = mock(PreparedStatement.class);
        var release = mock(PreparedStatement.class);
        when(connection.prepareStatement(startsWith("SELECT SHA2"))).thenReturn(key);
        when(connection.prepareStatement("SELECT GET_LOCK(?, 0)")).thenReturn(acquire);
        when(connection.prepareStatement(startsWith("SELECT job_id"))).thenReturn(check);
        when(connection.prepareStatement(startsWith("INSERT INTO solver_jobs"))).thenReturn(insert);
        when(connection.prepareStatement("SELECT RELEASE_LOCK(?)")).thenReturn(release);

        var keyResult = mock(ResultSet.class);
        var lockResult = mock(ResultSet.class);
        var busyResult = mock(ResultSet.class);
        var unlockResult = mock(ResultSet.class);
        when(key.executeQuery()).thenReturn(keyResult);
        when(keyResult.next()).thenReturn(true);
        when(keyResult.getString(1)).thenReturn("a".repeat(64));
        when(acquire.executeQuery()).thenReturn(lockResult);
        when(lockResult.next()).thenReturn(true);
        when(lockResult.getInt(1)).thenReturn(1);
        when(check.executeQuery()).thenReturn(busyResult);
        when(insert.executeUpdate()).thenReturn(1);
        when(release.executeQuery()).thenReturn(unlockResult);
        when(unlockResult.next()).thenReturn(true);
        when(unlockResult.getInt(1)).thenReturn(0);

        assertTrue(new SolverJobStore(new JdbcTemplate(pool)).reserve("HK-SYNTHETIC", "JOB-SYNTHETIC"));
        verify(connection).commit();
        verify(connection).abort(any());
        verify(connection, never()).close();
    }
}
