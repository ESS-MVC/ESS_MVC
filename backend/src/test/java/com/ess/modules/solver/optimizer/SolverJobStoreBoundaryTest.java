package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.ConnectionHolder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SolverJobStoreBoundaryTest {
    private static final String TERM = "HK-SCRATCH";
    private static final String JOB = "JOB-SCRATCH";
    private static final String KEY = "a".repeat(64);

    private static final class Fixture {
        final DataSource ds = mock(DataSource.class);
        final Connection conn = mock(Connection.class);
        final PreparedStatement key = mock(PreparedStatement.class);
        final PreparedStatement acquire = mock(PreparedStatement.class);
        final PreparedStatement scan = mock(PreparedStatement.class);
        final PreparedStatement retire = mock(PreparedStatement.class);
        final PreparedStatement insert = mock(PreparedStatement.class);
        final PreparedStatement release = mock(PreparedStatement.class);
        final ResultSet jobs = mock(ResultSet.class);
        final SolverJobStore store;

        Fixture() throws SQLException {
            when(ds.getConnection()).thenReturn(conn);
            when(conn.getAutoCommit()).thenReturn(true);
            when(conn.prepareStatement(startsWith("SELECT SHA2("))).thenReturn(key);
            when(conn.prepareStatement("SELECT GET_LOCK(?, 0)")).thenReturn(acquire);
            when(conn.prepareStatement(startsWith("SELECT job_id,"))).thenReturn(scan);
            when(conn.prepareStatement(startsWith("UPDATE solver_jobs SET status='FAILED'"))).thenReturn(retire);
            when(conn.prepareStatement(startsWith("INSERT INTO solver_jobs"))).thenReturn(insert);
            when(conn.prepareStatement("SELECT RELEASE_LOCK(?)")).thenReturn(release);
            var k = mock(ResultSet.class);
            when(k.next()).thenReturn(true);
            when(k.getString(1)).thenReturn(KEY);
            when(key.executeQuery()).thenReturn(k);
            when(scan.executeQuery()).thenReturn(jobs);
            var unlocked = nativeInt(1);
            when(release.executeQuery()).thenReturn(unlocked);
            when(insert.executeUpdate()).thenReturn(1);
            store = new SolverJobStore(new JdbcTemplate(ds));
        }

        static ResultSet nativeInt(int outcome) throws SQLException {
            var result = mock(ResultSet.class);
            when(result.next()).thenReturn(true);
            when(result.getInt(1)).thenReturn(outcome);
            return result;
        }

        void acquires(boolean yes) throws SQLException {
            var taken = nativeInt(yes ? 1 : 0);
            when(acquire.executeQuery()).thenReturn(taken);
        }
    }

    @Test
    void busyAdvisoryLockDoesNotTouchJobRowsOrTryToUnlockSomebodyElse() throws Exception {
        var f = new Fixture();
        f.acquires(false);
        assertFalse(f.store.reserve(TERM, JOB));
        verify(f.acquire).setString(1, KEY);
        verify(f.conn).close();
        verify(f.conn, never()).commit();
        verify(f.conn, never()).rollback();
        verify(f.conn, never()).abort(any());
        verifyNoInteractions(f.scan, f.retire, f.insert, f.release);
    }

    @Test
    void durableLiveLeaseRejectsDuplicateAndRecyclesOnlyAfterVerifiedUnlock() throws Exception {
        var f = new Fixture();
        f.acquires(true);
        when(f.jobs.next()).thenReturn(true);
        when(f.jobs.getBoolean("is_live")).thenReturn(true);
        assertFalse(f.store.reserve(TERM, JOB));
        verify(f.scan).setString(1, TERM);
        var order = inOrder(f.conn, f.release);
        order.verify(f.conn).setAutoCommit(false);
        order.verify(f.conn).rollback();
        order.verify(f.release).setString(1, KEY);
        order.verify(f.release).executeQuery();
        order.verify(f.conn).setAutoCommit(true);
        order.verify(f.conn).close();
        verify(f.conn, never()).commit();
        verifyNoInteractions(f.retire, f.insert);
    }

    @Test
    void expiredLeaseIsRetiredByItsIdBeforeSuccessorInsertAndCommitBeforeUnlock() throws Exception {
        var f = new Fixture();
        f.acquires(true);
        when(f.jobs.next()).thenReturn(true, false);
        when(f.jobs.getString("job_id")).thenReturn("JOB-EXPIRED");
        assertTrue(f.store.reserve(TERM, JOB));
        var order = inOrder(f.retire, f.insert, f.conn, f.release);
        order.verify(f.retire).setString(2, "JOB-EXPIRED");
        order.verify(f.retire).executeUpdate();
        order.verify(f.insert).setString(1, JOB);
        order.verify(f.insert).setString(2, TERM);
        order.verify(f.insert).executeUpdate();
        order.verify(f.conn).commit();
        order.verify(f.release).executeQuery();
        order.verify(f.conn).close();
        verify(f.conn, never()).rollback();
    }

    @Test
    void driverErrorAfterAcquiringLockRollsBackBeforeUnlockAndDoesNotMaskCause() throws Exception {
        var f = new Fixture();
        f.acquires(true);
        var bad = new SQLException("fixture statement failed", "HY000");
        when(f.insert.executeUpdate()).thenThrow(bad);
        var thrown = assertThrows(DataAccessResourceFailureException.class, () -> f.store.reserve(TERM, JOB));
        assertSame(bad, thrown.getCause());
        var order = inOrder(f.conn, f.release);
        order.verify(f.conn).rollback();
        order.verify(f.release).executeQuery();
        order.verify(f.conn).close();
        verify(f.conn, never()).commit();
    }

    @Test
    void queryTimeoutConfigurationFailureClosesStatementAndDiscardsUnprovenSession() throws Exception {
        var f = new Fixture();
        var bad = new SQLException("fixture timeout setter failed");
        doThrow(bad).when(f.acquire).setQueryTimeout(1);
        var thrown = assertThrows(DataAccessResourceFailureException.class, () -> f.store.reserve(TERM, JOB));
        assertSame(bad, thrown.getCause());
        verify(f.acquire).close();
        verify(f.acquire, never()).executeQuery();
        verify(f.conn).abort(any());
        verify(f.conn, never()).close();
        verifyNoInteractions(f.scan, f.retire, f.insert, f.release);
    }

    @Test
    void terminalWriteRefusesAutonomousConnectionAndReleasesItNormally() throws Exception {
        var f = new Fixture();
        assertThrows(IllegalStateException.class, () -> f.store.complete(JOB, "COMPLETED", result(4L), 80L, null));
        verify(f.conn, never()).prepareStatement(startsWith("UPDATE solver_jobs"));
        verify(f.conn).close();
    }

    @Test
    void terminalWriteUsesBoundConnectionAndNeverCommitsOrClosesDraftTransaction() throws Exception {
        var f = new Fixture();
        var s = bindTerminal(f);
        try {
            when(s.executeUpdate()).thenReturn(1);
            f.store.complete(JOB, "COMPLETED", result(4L), 80L, "detail");
            verify(s).setQueryTimeout(intThat(x -> x>=1 && x<=12));
            verify(s).setString(1, "COMPLETED");
            verify(s).setObject(2, 4L, Types.BIGINT);
            verify(s).setDouble(3, 7.5);
            verify(s).setInt(4, 2);
            verify(s).setDouble(5, 3.0);
            verify(s).setLong(6, 80L);
            verify(s).setString(7, "detail");
            verify(s).setString(8, JOB);
            verify(s).close();
            verify(f.conn, never()).close();
            verify(f.conn, never()).commit();
        } finally { TransactionSynchronizationManager.unbindResource(f.ds); }
    }

    @Test
    void expiredCasSignals409AndDoesNotCloseTransactionBoundConnection() throws Exception {
        var f = new Fixture();
        var s = bindTerminal(f);
        try {
            when(s.executeUpdate()).thenReturn(0);
            var conflict = assertThrows(BusinessException.class,
                    () -> f.store.complete(JOB, "INFEASIBLE", result(null), 81L, null));
            assertEquals(409, conflict.getCode());
            verify(s).setObject(2, null, Types.BIGINT);
            verify(f.conn, never()).commit();
            verify(f.conn, never()).close();
        } finally { TransactionSynchronizationManager.unbindResource(f.ds); }
    }

    @Test
    void terminalWritePropagatesDatabaseFailureWithoutReturningBoundConnectionToPool() throws Exception {
        var f = new Fixture();
        var s = bindTerminal(f);
        var bad = new SQLException("fixture terminal update failure");
        try {
            when(s.executeUpdate()).thenThrow(bad);
            var failure = assertThrows(DataAccessResourceFailureException.class,
                    () -> f.store.complete(JOB, "COMPLETED", result(4L), 80L, null));
            assertSame(bad, failure.getCause());
            verify(s).close();
            verify(f.conn, never()).commit();
            verify(f.conn, never()).close();
        } finally { TransactionSynchronizationManager.unbindResource(f.ds); }
    }

    private PreparedStatement bindTerminal(Fixture f) throws SQLException {
        var s = mock(PreparedStatement.class);
        when(f.conn.prepareStatement(startsWith("UPDATE solver_jobs SET status=?"))).thenReturn(s);
        var holder = new ConnectionHolder(f.conn);
        holder.setTimeoutInSeconds(12);
        TransactionSynchronizationManager.bindResource(f.ds, holder);
        return s;
    }

    private AlgorithmResultDTO result(Long schedule) {
        return AlgorithmResultDTO.builder().scheduleId(schedule).fitnessScore(7.5).hardViolations(2)
                .softPenalties(3.0).build();
    }
}
