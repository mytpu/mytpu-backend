package org.mytpu.assistant.eval.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.mytpu.assistant.eval.EvalReport;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Прогоны замера: запуск, завершение с отчётом, список последних и полный отчёт по id. */
@Component
public class JdbcEvalRunStore implements EvalRunStore {
    private static final Logger log = LoggerFactory.getLogger(JdbcEvalRunStore.class);
    private static final String SUMMARY = """
            SELECT id, started_at, finished_at, status, total, errors, tool_rate, args_rate, answer_rate, direct_rate,
                   average_millis, p95_millis, tool_threshold_met, answer_threshold_met, direct_threshold_met,
                   prompt_tokens, completion_tokens, cost_configured, estimated_cost
            FROM assistant_eval_runs
            """;

    private final EvalDatabase database;
    private final JsonMapper json;

    public JdbcEvalRunStore(EvalDatabase database, JsonMapper json) {
        this.database = database;
        this.json = json;
    }

    @Override
    public long create(int total) {
        try {
            EvalDatabase.Database db = database.get();
            Long id = db.transactions().execute(status -> {
                db.jdbc().sql("UPDATE assistant_eval_runs SET status = 'failed', finished_at = now(), "
                        + "error_code = 'interrupted' WHERE status = 'running'").update();
                return db.jdbc().sql("INSERT INTO assistant_eval_runs (total) VALUES (:total) RETURNING id")
                        .param("total", total)
                        .query(Long.class)
                        .single();
            });
            return id == null ? 0 : id;
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public void complete(long id, EvalReport report) {
        try {
            database.get().jdbc().sql("""
                            UPDATE assistant_eval_runs
                            SET finished_at = now(), status = 'done', total = :total, errors = :errors,
                                tool_rate = :toolRate, args_rate = :argsRate, answer_rate = :answerRate,
                                direct_rate = :directRate, average_millis = :averageMillis, p95_millis = :p95Millis,
                                tool_threshold_met = :toolMet, answer_threshold_met = :answerMet,
                                direct_threshold_met = :directMet, prompt_tokens = :promptTokens,
                                completion_tokens = :completionTokens, cost_configured = :costConfigured,
                                estimated_cost = :estimatedCost, report = CAST(:report AS jsonb), error_code = null
                            WHERE id = :id
                            """)
                    .param("id", id)
                    .param("total", report.total())
                    .param("errors", report.errors())
                    .param("toolRate", report.toolRate())
                    .param("argsRate", report.argsRate())
                    .param("answerRate", report.answerRate())
                    .param("directRate", report.directRate())
                    .param("averageMillis", report.averageMillis())
                    .param("p95Millis", report.p95Millis())
                    .param("toolMet", report.toolThresholdMet())
                    .param("answerMet", report.answerThresholdMet())
                    .param("directMet", report.directThresholdMet())
                    .param("promptTokens", report.promptTokens())
                    .param("completionTokens", report.completionTokens())
                    .param("costConfigured", report.costConfigured())
                    .param("estimatedCost", report.estimatedCost())
                    .param("report", json.writeValueAsString(report))
                    .update();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public void fail(long id, String errorCode) {
        try {
            database.get().jdbc().sql("UPDATE assistant_eval_runs SET finished_at = now(), status = 'failed', "
                            + "error_code = :code WHERE id = :id")
                    .param("code", errorCode)
                    .param("id", id)
                    .update();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public List<RunSummary> list(int limit) {
        try {
            return database.get().jdbc().sql(SUMMARY + " ORDER BY id DESC LIMIT :limit")
                    .param("limit", limit)
                    .query((rs, row) -> summary(rs))
                    .list();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public Optional<RunDetail> find(long id) {
        try {
            return database.get().jdbc().sql("SELECT id, started_at, finished_at, status, total, errors, tool_rate, "
                            + "args_rate, answer_rate, direct_rate, average_millis, p95_millis, tool_threshold_met, "
                            + "answer_threshold_met, direct_threshold_met, prompt_tokens, completion_tokens, "
                            + "cost_configured, estimated_cost, report::text AS report, error_code "
                            + "FROM assistant_eval_runs WHERE id = :id")
                    .param("id", id)
                    .query((rs, row) -> {
                        String report = rs.getString("report");
                        return new RunDetail(summary(rs), rs.getString("error_code"),
                                report == null ? null : json.readValue(report, EvalReport.class));
                    })
                    .optional();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    private static RunSummary summary(ResultSet rs) throws SQLException {
        return new RunSummary(
                rs.getLong("id"),
                instant(rs.getTimestamp("started_at")),
                instant(rs.getTimestamp("finished_at")),
                rs.getString("status"),
                rs.getInt("total"),
                integer(rs, "errors"),
                number(rs, "tool_rate"),
                number(rs, "args_rate"),
                number(rs, "answer_rate"),
                number(rs, "direct_rate"),
                number(rs, "average_millis"),
                longValue(rs, "p95_millis"),
                bool(rs, "tool_threshold_met"),
                bool(rs, "answer_threshold_met"),
                bool(rs, "direct_threshold_met"),
                longValue(rs, "prompt_tokens"),
                longValue(rs, "completion_tokens"),
                bool(rs, "cost_configured"),
                number(rs, "estimated_cost"));
    }

    private static Instant instant(Timestamp value) {
        return value == null ? null : value.toInstant();
    }

    private static Integer integer(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Long longValue(ResultSet rs, String column) throws SQLException {
        long value = rs.getLong(column);
        return rs.wasNull() ? null : value;
    }

    private static Double number(ResultSet rs, String column) throws SQLException {
        double value = rs.getDouble(column);
        return rs.wasNull() ? null : value;
    }

    private static Boolean bool(ResultSet rs, String column) throws SQLException {
        boolean value = rs.getBoolean(column);
        return rs.wasNull() ? null : value;
    }

    private static EvalStoreUnavailableException unavailable(DataAccessException e) {
        log.warn("БД замера недоступна: {}", e.getClass().getSimpleName());
        return new EvalStoreUnavailableException();
    }
}
