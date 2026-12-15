package org.mytpu.assistant.eval.admin;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import org.flywaydb.core.Flyway;
import org.mytpu.assistant.eval.EvalQuestion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Вопросы замера в БД assistant: отдельный источник данных и своя история Flyway
 * ({@code assistant_eval_schema_history}), не зависящие от {@code mytpu.assistant.history.enabled}.
 * Подключение и миграция создаются при первом обращении, поэтому без БД чат стартует и работает, а API замера
 * отвечает 503. Тексты вопросов и значения полей в журнал не попадают.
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

    private record Database(JdbcClient jdbc, TransactionTemplate transactions) {
    }

    private final String url;
    private final String username;
    private final String password;
    private final JsonMapper json;
    private volatile Database database;

    public JdbcEvalQuestionStore(@Value("${mytpu.assistant.eval.url:}") String url,
                                 @Value("${mytpu.assistant.eval.username:assistant}") String username,
                                 @Value("${mytpu.assistant.eval.password:}") String password,
                                 JsonMapper json) {
        this.url = url;
        this.username = username;
        this.password = password;
        this.json = json;
    }

    @Override
    public List<EvalQuestion> list() {
        try {
            return database().jdbc().sql(SELECT).query((rs, row) -> map(rs)).list();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public int count() {
        try {
            return database().jdbc().sql("SELECT count(*) FROM assistant_eval_questions")
                    .query(Long.class).single().intValue();
        } catch (DataAccessException e) {
            throw unavailable(e);
        }
    }

    @Override
    public int insertMissing(List<EvalQuestion> questions) {
        try {
            Database db = database();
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

    private Database database() {
        Database current = database;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (database != null) {
                return database;
            }
            if (url == null || url.isBlank()) {
                throw new EvalStoreUnavailableException();
            }
            DriverManagerDataSource dataSource = new DriverManagerDataSource(url, username, password);
            // Как у истории: недоступная БД не должна держать запрос консоли бесконечно
            Properties timeouts = new Properties();
            timeouts.setProperty("connectTimeout", "2");
            timeouts.setProperty("socketTimeout", "3");
            timeouts.setProperty("loginTimeout", "2");
            dataSource.setConnectionProperties(timeouts);
            try {
                Flyway.configure()
                        .dataSource(dataSource)
                        .locations("classpath:db/eval")
                        .table("assistant_eval_schema_history")
                        .load()
                        .migrate();
            } catch (RuntimeException e) {
                log.warn("БД вопросов замера недоступна: {}", e.getClass().getSimpleName());
                throw new EvalStoreUnavailableException();
            }
            database = new Database(JdbcClient.create(dataSource),
                    new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
            return database;
        }
    }

    private static EvalStoreUnavailableException unavailable(DataAccessException e) {
        log.warn("БД вопросов замера недоступна: {}", e.getClass().getSimpleName());
        return new EvalStoreUnavailableException();
    }
}
