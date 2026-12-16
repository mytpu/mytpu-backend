package org.mytpu.assistant.eval.admin;

import java.util.Properties;

import org.flywaydb.core.Flyway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Ленивое подключение к БД assistant для замера: вопросы и прогоны лежат в одной схеме со своей историей Flyway.
 * Без настроенного адреса БД бросает {@link EvalStoreUnavailableException}; чат при этом продолжает работать.
 */
@Component
class EvalDatabase {
    private static final Logger log = LoggerFactory.getLogger(EvalDatabase.class);

    record Database(JdbcClient jdbc, TransactionTemplate transactions) {
    }

    private final String url;
    private final String username;
    private final String password;
    private volatile Database database;

    EvalDatabase(@Value("${mytpu.assistant.eval.url:}") String url,
                 @Value("${mytpu.assistant.eval.username:assistant}") String username,
                 @Value("${mytpu.assistant.eval.password:}") String password) {
        this.url = url;
        this.username = username;
        this.password = password;
    }

    Database get() {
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
                log.warn("БД замера недоступна: {}", e.getClass().getSimpleName());
                throw new EvalStoreUnavailableException();
            }
            database = new Database(JdbcClient.create(dataSource),
                    new TransactionTemplate(new DataSourceTransactionManager(dataSource)));
            return database;
        }
    }
}
