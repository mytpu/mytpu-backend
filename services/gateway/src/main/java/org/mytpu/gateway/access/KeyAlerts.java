package org.mytpu.gateway.access;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.io.entity.EntityUtils;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;
import org.mytpu.gateway.connectors.SsrfGuard;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Оповещение по вебхуку о событиях мастер-ключей
 * (ловушки, компрометация групп, всплески новых подсетей, истечение срока).
 * Адрес вебхука с токеном бота читается из секрета и никогда не выводится в лог.
 * Адрес в интернете проверяет {@link SsrfGuard} тем же способом, что и адреса коннекторов: он же резолвер
 * HTTP-клиента, поэтому соединение идёт ровно к проверенным адресам и подмена DNS между проверкой и
 * соединением (DNS rebinding) не проходит. Петля ({@code 127.0.0.1}, {@code localhost}, {@code [::1]})
 * остаётся для локальной отладки: имя там не резолвится в чужой адрес.
 */
@Component
public class KeyAlerts implements DisposableBean {
    private static final Logger log = LoggerFactory.getLogger(KeyAlerts.class);
    private static final int MAX_QUEUED = 100;

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final KeyLifecycleProperties properties;
    private final URI webhook;
    private final boolean enabled;
    private final boolean local;
    private final HttpClient httpClient;
    private final CloseableHttpClient guarded;
    private final Cache<String, Boolean> recent;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final AtomicInteger queued = new AtomicInteger();
    private final AtomicLong dropped = new AtomicLong();

    public KeyAlerts(JdbcClient jdbc, JsonMapper json, KeyLifecycleProperties properties, SsrfGuard guard,
                     @Value("${key_alert_webhook:}") String webhookUrl) {
        this.jdbc = jdbc;
        this.json = json;
        this.properties = properties;
        URI target = parse(webhookUrl);
        if (target == null) {
            this.enabled = false;
            this.webhook = null;
            this.local = false;
            log.info("Оповещения о событиях ключей выключены");
        } else if (problem(target) != null) {
            this.enabled = false;
            this.webhook = null;
            this.local = false;
            log.warn("Оповещения о событиях ключей выключены: адрес вебхука не поддерживается");
        } else {
            this.enabled = true;
            this.webhook = target;
            this.local = loopback(target);
        }
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(properties.alerts().timeout())
                .build();
        this.guarded = enabled && !local ? HttpClients.custom()
                .setConnectionManager(PoolingHttpClientConnectionManagerBuilder.create()
                        .setDnsResolver(guard)
                        .setDefaultConnectionConfig(ConnectionConfig.custom()
                                .setConnectTimeout(Timeout.of(properties.alerts().timeout())).build())
                        .setMaxConnTotal(4)
                        .setMaxConnPerRoute(2)
                        .build())
                .disableRedirectHandling()
                .disableAutomaticRetries()
                .disableCookieManagement()
                .disableAuthCaching()
                .build() : null;
        this.recent = Caffeine.newBuilder()
                .expireAfterWrite(properties.alerts().repeatAfter())
                .maximumSize(10_000)
                .build();
    }

    /**
     * Отправляет оповещение о событии ключа, если канал включён и событие входит в список отслеживаемых.
     * Одинаковые события одного ключа дедуплицируются на период {@code repeatAfter}.
     */
    public void send(String clientId, String event, String subnet, String detail) {
        if (!enabled || !properties.alerts().events().contains(event)) {
            return;
        }
        // Приостановка группы — одно оповещение на ловушку, а не на каждый ключ группы
        String dedupKey = KeyEvents.GROUP_SUSPENDED.equals(event) ? event + '|' + detail : clientId + '|' + event;
        if (recent.asMap().putIfAbsent(dedupKey, Boolean.TRUE) != null) {
            return;
        }
        if (queued.incrementAndGet() > MAX_QUEUED) {
            recent.invalidate(dedupKey);
            queued.decrementAndGet();
            long total = dropped.incrementAndGet();
            if (Long.bitCount(total) == 1) {
                log.warn("Очередь оповещений переполнена, оповещение отброшено (всего отброшено {})", total);
            }
            return;
        }
        executor.submit(() -> {
            try {
                dispatch(clientId, event, subnet, detail);
            } finally {
                queued.decrementAndGet();
            }
        });
    }

    private void dispatch(String clientId, String event, String subnet, String detail) {
        try {
            String owner = findOwner(clientId);
            StringBuilder text = new StringBuilder();
            text.append("Событие: ").append(event).append('\n');
            text.append("Ключ: ").append(clientId);
            if (owner != null && !owner.isBlank()) {
                text.append(" (").append(owner).append(')');
            }
            if (subnet != null && !subnet.isBlank()) {
                text.append(", подсеть: ").append(subnet);
            }
            if (detail != null && !detail.isBlank()) {
                text.append(", детали: ").append(detail);
            }

            String body = json.writeValueAsString(Map.of("text", text.toString()));
            int status = local ? sendLocal(body) : sendPublic(body);
            if (status < 200 || status >= 300) {
                log.warn("Оповещение не доставлено: статус {}", status);
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("Оповещение не доставлено: {}", e.getClass().getName());
        }
    }

    /** Отладка: адрес на петле, резолвить нечего. */
    private int sendLocal(String body) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(webhook)
                .timeout(properties.alerts().timeout())
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        return httpClient.send(request, HttpResponse.BodyHandlers.discarding()).statusCode();
    }

    /** Адрес в интернете: соединение идёт к адресам, которые проверил {@link SsrfGuard}; прокси и редиректов нет. */
    private int sendPublic(String body) throws IOException {
        HttpPost post = new HttpPost(webhook);
        post.setEntity(new StringEntity(body, ContentType.APPLICATION_JSON));
        post.setConfig(RequestConfig.custom()
                .setConnectionRequestTimeout(Timeout.ofSeconds(1))
                .setResponseTimeout(Timeout.of(properties.alerts().timeout()))
                .setRedirectsEnabled(false)
                .build());
        return guarded.execute(post, response -> {
            int status = response.getCode();
            EntityUtils.consumeQuietly(response.getEntity());
            return status;
        });
    }

    /** Имя места — только у ловушки; у настоящего ключа {@code owner} — ФИО, во внешний мессенджер его не шлём. */
    private String findOwner(String clientId) {
        try {
            return jdbc.sql("SELECT owner FROM api_clients WHERE id = :id AND decoy")
                    .param("id", clientId)
                    .query(String.class)
                    .optional()
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    static boolean safeUrl(String url) {
        URI uri = parse(url);
        return uri != null && problem(uri) == null;
    }

    /** Адрес вебхука: петля для отладки или https на имя в интернете, порт 443, без логина в адресе. */
    private static String problem(URI uri) {
        String host = uri.getHost();
        if (host == null) {
            return "url_host";
        }
        if ("api.telegram.org".equalsIgnoreCase(host) || "api.telegram.org.".equalsIgnoreCase(host)) {
            return "url_telegram";
        }
        if (loopback(uri)) {
            boolean scheme = "https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme());
            return scheme ? null : "url_scheme";
        }
        // IP-литерал, порт, логин в адресе и http — не годятся; адреса имени проверит резолвер при соединении
        return SsrfGuard.requestAllowed(uri) ? null : "url_host";
    }

    private static boolean loopback(URI uri) {
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        return host.equals("127.0.0.1") || host.equals("localhost") || host.equals("[::1]");
    }

    private static URI parse(String url) {
        if (url == null || url.isBlank()) {
            return null;
        }
        try {
            return URI.create(url.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    @Override
    public void destroy() {
        executor.shutdownNow();
        if (guarded != null) {
            try {
                guarded.close();
            } catch (IOException e) {
                log.debug("Клиент оповещений не закрыт: {}", e.getClass().getSimpleName());
            }
        }
    }
}
