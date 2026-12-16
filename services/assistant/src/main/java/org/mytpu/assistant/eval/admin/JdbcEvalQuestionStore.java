package org.mytpu.assistant.eval.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Map;

import org.mytpu.assistant.eval.EvalQuestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Вопросы замера в БД assistant (таблица {@code assistant_eval_questions}). Подключение и миграции — через
 * {@link EvalDatabase}; без БД API замера отвечает 503, чат продолжает работать.
 */
@Component
public class JdbcEvalQuestionStore implements EvalQuestionStore {
    private static final Logger log = LoggerFactory.getLogger(JdbcEvalQuestionStore.class);
    private static final String SELECT = """
            SELECT id, question, intent, tool, args::text AS args, must_contain::text AS must_contain,
                   source, direct_ok, trap
            FROM assistant_eval_questions
            ORDER BY id
            """;
    private static final String INSERT = """
            INSERT INTO assistant_eval_questions
                (id, question, intent, tool, args, must_contain, source, direct_ok, trap)
            VALUES (:id, :question, :intent, :tool, CAST(:args AS jsonb), CAST(:facts AS jsonb),
                    :source, :directOk, :trap)
            ON CONFLICT (id) DO NOTHING
            """;
    private static final TypeReference<Map<String, String>> ARGS = new TypeReference<>() {
    };
    private static final TypeReference<List<String>> FACTS = new TypeReference<>() {
    };

    private final EvalDatabase database;
    private final JsonMapper json;

    public JdbcEvalQuestionStore(EvalDatabase database, JsonMapper json) {
        this.database = database;
        this.json = json;
    }

    @Override
    public List<EvalQuestion> list() {
        try {
            return database.get().jdbc().sql(SELECT).query((rs, row) -> map(rs)).list();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public int count() {
        try {
            return database.get().jdbc().sql("SELECT count(*) FROM assistant_eval_questions")
                    .query(Long.class).single().intValue();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public int insertMissing(List<EvalQuestion> questions) {
        try {
            EvalDatabase.Database db = database.get();
            Integer added = db.transactions().execute(status -> {
                int count = 0;
                for (EvalQuestion q : questions) {
                    count += db.jdbc().sql(INSERT)
                            .param("id", q.id())
                            .param("question", q.question())
                            .param("intent", q.intent())
                            .param("tool", q.tool(), Types.VARCHAR)
                            .param("args", q.tool() == null ? null : json.writeValueAsString(q.args()), Types.VARCHAR)
                            .param("facts", json.writeValueAsString(q.mustContain()), Types.VARCHAR)
                            .param("source", q.source(), Types.VARCHAR)
                            .param("directOk", q.directOk())
                            .param("trap", q.trap(), Types.VARCHAR)
                            .update();
                }
                return count;
            });
            return added == null ? 0 : added;
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    private EvalQuestion map(ResultSet rs) throws SQLException {
        String args = rs.getString("args");
        String facts = rs.getString("must_contain");
        return new EvalQuestion(
                rs.getString("id"),
                rs.getString("question"),
                rs.getString("intent"),
                rs.getString("tool"),
                args == null ? Map.of() : json.readValue(args, ARGS),
                facts == null ? List.of() : json.readValue(facts, FACTS),
                rs.getString("source"),
                rs.getBoolean("direct_ok"),
                rs.getString("trap"));
    }

    private static EvalStoreUnavailableException unavailable(DataAccessException e) {
        log.warn("БД вопросов замера недоступна: {}", e.getClass().getSimpleName());
        return new EvalStoreUnavailableException();
    }
}
