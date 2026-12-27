package com.ess.modules.solver.optimizer;

import com.ess.common.exception.BusinessException;
import com.ess.modules.solver.validator.AlgorithmResultDTO;
import com.zaxxer.hikari.HikariDataSource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * ESS-186: A PROCESSING row is an absolute lease on the shared primary.
 * A session-scoped advisory lock serializes admission only; completion uses the job row as a fence.
 */
@Slf4j
@Component
class SolverJobStore {
    static final int LEASE_SECONDS = 240;
    private static final String EXPIRY = "DATE_SUB(CURRENT_TIMESTAMP, INTERVAL " + LEASE_SECONDS + " SECOND)";
    private static final String EXPIRED = "(started_at IS NULL OR started_at <= " + EXPIRY + ")";
    private static final String LIVE = "started_at > " + EXPIRY;
    private static final String TERM_MATCH = "BINARY UPPER(TRIM(academic_term)) = BINARY UPPER(TRIM(?))";
    private static final String RECOVERY = "UPDATE solver_jobs SET status='FAILED', progress_percent=0, "
            + "completed_at=CURRENT_TIMESTAMP, error_message=? WHERE status='PROCESSING' AND " + EXPIRED;
    private static final String RECOVERY_NOTE = "Crash Recovery: Tác vụ xếp lịch đã hết thời hạn xử lý.";
    private static final int ADMISSION_STATEMENT_SECONDS = 1;

    private final DataSource dataSource;
    private final JdbcTemplate jdbc;

    SolverJobStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        this.dataSource = Objects.requireNonNull(jdbc.getDataSource());
    }

    boolean reserve(String term, String jobId) {
        Connection connection = null;
        String lockKey = null;
        boolean acquired = false;
        boolean reusable = false;
        boolean committed = false;
        boolean originalAutoCommit = true;
        try {
            connection = dataSource.getConnection();
            originalAutoCommit = connection.getAutoCommit();
            lockKey = lockKey(connection, term);
            try (PreparedStatement sql = admissionStatement(connection, "SELECT GET_LOCK(?, 0)")) {
                sql.setString(1, lockKey);
                try (var result = sql.executeQuery()) {
                    if (!result.next()) throw new SQLException("GET_LOCK returned no result");
                    int outcome = result.getInt(1);
                    if (result.wasNull()) throw new SQLException("GET_LOCK returned NULL");
                    if (outcome == 0) {
                        reusable = true;
                        return false;
                    }
                    if (outcome != 1) throw new SQLException("Unexpected GET_LOCK result");
                    acquired = true;
                }
            }

            connection.setAutoCommit(false);
            List<String> expiredIds = new ArrayList<>();
            try (PreparedStatement sql = admissionStatement(connection,
                    "SELECT job_id, (" + LIVE + ") AS is_live FROM solver_jobs "
                            + "WHERE status='PROCESSING' AND " + TERM_MATCH)) {
                sql.setString(1, term);
                try (var jobs = sql.executeQuery()) {
                    while (jobs.next()) {
                        if (jobs.getBoolean("is_live")) return false;
                        expiredIds.add(jobs.getString("job_id"));
                    }
                }
            }

            // Use the job's existing unique key for updates rather than lock other terms in a scan.
            for (String expiredId : expiredIds) {
                try (PreparedStatement sql = admissionStatement(connection, RECOVERY + " AND job_id=?")) {
                    sql.setString(1, RECOVERY_NOTE);
                    sql.setString(2, expiredId);
                    sql.executeUpdate();
                }
            }
            try (PreparedStatement sql = admissionStatement(connection,
                    "INSERT INTO solver_jobs(job_id, academic_term, status, progress_percent, started_at, updated_at) "
                            + "VALUES (?, ?, 'PROCESSING', 5, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)")) {
                sql.setString(1, jobId);
                sql.setString(2, term);
                if (sql.executeUpdate() != 1) throw new SQLException("Solver job was not inserted");
            }
            connection.commit();
            committed = true;
            return true;
        } catch (SQLException failure) {
            throw new DataAccessResourceFailureException("Không thể tiếp nhận tác vụ xếp lịch.", failure);
        } finally {
            if (connection != null) {
                if (acquired) {
                    try {
                        if (!committed) connection.rollback();
                        release(connection, lockKey);
                        connection.setAutoCommit(originalAutoCommit);
                        reusable = true;
                    } catch (SQLException unsafe) {
                        log.warn("Discarding a solver admission connection whose unlock could not be verified", unsafe);
                    }
                }
                releaseToPoolOrDiscard(connection, reusable);
            }
        }
    }

    private PreparedStatement admissionStatement(Connection connection, String statement) throws SQLException {
        PreparedStatement sql = connection.prepareStatement(statement);
        try {
            sql.setQueryTimeout(ADMISSION_STATEMENT_SECONDS);
            return sql;
        } catch (SQLException failure) {
            sql.close();
            throw failure;
        }
    }

    String lockKey(Connection connection, String term) throws SQLException {
        // The same SQL normalization is used for the key and for the row lookup. Namespace
        // by catalog; SQL SHA2 is only a compact name within the MySQL 64-character limit.
        try (PreparedStatement sql = admissionStatement(connection,
                "SELECT SHA2(CONCAT(CHAR_LENGTH(DATABASE()), ':', DATABASE(), "
                        + "':ess-solver-admission:', UPPER(TRIM(?))), 256)")) {
            sql.setString(1, term);
            try (var result = sql.executeQuery()) {
                if (!result.next()) throw new SQLException("No solver lock key");
                String key = result.getString(1);
                if (key == null || key.length() != 64) throw new SQLException("Invalid solver lock key");
                return key;
            }
        }
    }

    private void release(Connection connection, String lockKey) throws SQLException {
        try (PreparedStatement sql = admissionStatement(connection, "SELECT RELEASE_LOCK(?)")) {
            sql.setString(1, lockKey);
            try (var result = sql.executeQuery()) {
                if (!result.next() || result.getInt(1) != 1 || result.wasNull()) {
                    throw new SQLException("Solver session did not verify RELEASE_LOCK");
                }
            }
        }
    }

    private void releaseToPoolOrDiscard(Connection connection, boolean reusable) {
        if (!reusable) {
            // A plain pooled close could leave an acquired named lock on the physical session.
            try {
                if (dataSource instanceof HikariDataSource pool) {
                    pool.evictConnection(connection);
                } else {
                    connection.abort(Runnable::run);
                }
            } catch (RuntimeException | SQLException unsafe) {
                log.error("Unable to discard solver admission connection; it will not be returned to the pool", unsafe);
            }
            return;
        }
        try {
            connection.close();
        } catch (SQLException failure) {
            log.warn("Could not close solver admission connection", failure);
        }
    }

    void complete(String jobId, String status, AlgorithmResultDTO result, long elapsed, String error) {
        Connection connection = DataSourceUtils.getConnection(dataSource);
        int changed;
        try {
            if (!DataSourceUtils.isConnectionTransactional(connection, dataSource)) {
                throw new IllegalStateException("Solver terminal CAS must run in the draft transaction");
            }
            try (PreparedStatement sql = connection.prepareStatement(
                    "UPDATE solver_jobs SET status=?,progress_percent=100,schedule_id=?,fitness_score=?,"
                            + "hard_violations=?,soft_penalties=?,execution_time_millis=?,error_message=?,"
                            + "completed_at=CURRENT_TIMESTAMP WHERE job_id=? AND status='PROCESSING' AND " + LIVE)) {
                DataSourceUtils.applyTransactionTimeout(sql, dataSource);
                sql.setString(1, status);
                sql.setObject(2, result.getScheduleId(), java.sql.Types.BIGINT);
                sql.setDouble(3, result.getFitnessScore());
                sql.setInt(4, result.getHardViolations());
                sql.setDouble(5, result.getSoftPenalties());
                sql.setLong(6, elapsed);
                sql.setString(7, error);
                sql.setString(8, jobId);
                changed = sql.executeUpdate();
            }
        } catch (SQLException failure) {
            throw new DataAccessResourceFailureException("Không thể lưu trạng thái cuối của tác vụ xếp lịch.", failure);
        } finally {
            DataSourceUtils.releaseConnection(connection, dataSource);
        }
        if (changed != 1) {
            throw new BusinessException(409, "Tác vụ xếp lịch không còn hiệu lực để lưu kết quả.");
        }
    }

    boolean fail(String jobId, long elapsed, String error) {
        return jdbc.update("UPDATE solver_jobs SET status='FAILED',progress_percent=0,execution_time_millis=?,"
                        + "error_message=?,completed_at=CURRENT_TIMESTAMP WHERE job_id=? AND status='PROCESSING'",
                elapsed, error, jobId) == 1;
    }

    void expireJob(String jobId) {
        jdbc.update(RECOVERY + " AND job_id=?", RECOVERY_NOTE, jobId);
    }

    @Scheduled(fixedDelay = 30_000)
    void recoverPeriodically() {
        recoverExpired();
    }

    int recoverExpired() {
        return jdbc.update(RECOVERY, RECOVERY_NOTE);
    }

    boolean hasLiveTerm(String term) {
        Boolean live = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM solver_jobs WHERE status='PROCESSING' AND "
                + TERM_MATCH + " AND " + LIVE + ")", Boolean.class, term);
        return Boolean.TRUE.equals(live);
    }
}
