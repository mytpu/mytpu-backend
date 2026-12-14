package org.mytpu.gateway.connectors;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Секреты коннекторов ({@code connector_secrets}): AES-256-GCM, мастер-ключ сейфа — файл-секрет {@code connector_vault_key}
 * (32 байта в base64url), AAD = id коннектора + имя секрета + origin ({@link ConnectorSpec#secretOrigin()}) — строку нельзя
 * переставить к другому коннектору, а секрет — отправить по другому адресу: версия с иным origin его не получит.
 * Значения не возвращаются ни одним ответом API и не пишутся в журналы; без мастер-ключа секреты недоступны.
 *
 * <p>Рядом с шифротекстом лежит версия ключа ({@code key_id} — отпечаток ключа): ротация {@code connector_vault_key}
 * не делает сохранённые секреты нечитаемыми. Старый ключ передаётся в {@code connector_vault_key_old} (несколько —
 * через запятую) и годится только для расшифровки; запись всегда идёт текущим ключом. Строки, сохранённые до
 * версионирования, читаются перебором настроенных ключей.
 */
@Component
public class ConnectorSecrets {
    private static final int NONCE_BYTES = 12;
    private static final int TAG_BITS = 128;
    private static final int KEY_ID_CHARS = 16;

    private final JdbcClient jdbc;
    private final SecretKeySpec current;
    private final String currentId;
    private final Map<String, SecretKeySpec> keys;
    private final SecureRandom random = new SecureRandom();

    public ConnectorSecrets(JdbcClient jdbc, @Value("${connector_vault_key:}") String vaultKey,
                            @Value("${connector_vault_key_old:}") String oldKeys) {
        this.jdbc = jdbc;
        Map<String, SecretKeySpec> all = new LinkedHashMap<>();
        SecretKeySpec key = null;
        String id = "";
        if (vaultKey != null && !vaultKey.isBlank()) {
            byte[] raw = decode(vaultKey.trim());
            key = new SecretKeySpec(raw, "AES");
            id = keyId(raw);
            all.put(id, key);
        }
        // Старые ключи — только для чтения: после ротации ими уже ничего не подписывают
        for (String old : oldKeys == null ? new String[0] : oldKeys.split("[,;\\s]+")) {
            if (old.isBlank()) {
                continue;
            }
            byte[] raw = decode(old.trim());
            all.putIfAbsent(keyId(raw), new SecretKeySpec(raw, "AES"));
        }
        this.current = key;
        this.currentId = id;
        this.keys = Map.copyOf(all);
    }

    public boolean available() {
        return current != null;
    }

    /** Версия текущего ключа — она записывается вместе с секретом. */
    public String currentKeyId() {
        return currentId;
    }

    public void put(String connectorId, String name, String origin, String value) {
        requireKey();
        byte[] nonce = new byte[NONCE_BYTES];
        random.nextBytes(nonce);
        byte[] sealed = crypt(Cipher.ENCRYPT_MODE, nonce, aad(connectorId, name, origin), value.getBytes(StandardCharsets.UTF_8), current);
        jdbc.sql("""
                        INSERT INTO connector_secrets (connector_id, name, origin, key_id, nonce, ciphertext, updated_at)
                        VALUES (:id, :name, :origin, :key_id, :nonce, :data, now())
                        ON CONFLICT (connector_id, name) DO UPDATE SET origin = EXCLUDED.origin, key_id = EXCLUDED.key_id,
                            nonce = EXCLUDED.nonce, ciphertext = EXCLUDED.ciphertext, updated_at = now()
                        """)
                .param("id", connectorId).param("name", name).param("origin", origin).param("key_id", currentId)
                .param("nonce", nonce).param("data", sealed).update();
    }

    /** Секрет для этого origin; задан для другого — пусто (см. {@link #exists}). */
    public Optional<String> get(String connectorId, String name, String origin) {
        if (current == null) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT nonce, ciphertext, key_id FROM connector_secrets WHERE connector_id = :id AND name = :name AND origin = :origin")
                .param("id", connectorId).param("name", name).param("origin", origin)
                .query((rs, n) -> decrypt(connectorId, name, origin, rs.getBytes("nonce"), rs.getBytes("ciphertext"),
                        rs.getString("key_id")))
                .optional();
    }

    /**
     * Расшифровка строки: ключ берётся по записанной версии; если версии нет (строка до версионирования) или такого
     * ключа в настройках уже нет — перебираются все настроенные. Подмена ключа не проходит: AAD и тег GCM решают.
     */
    String decrypt(String connectorId, String name, String origin, byte[] nonce, byte[] ciphertext, String keyId) {
        SecretKeySpec key = keyId == null || keyId.isBlank() ? null : keys.get(keyId);
        if (key != null) {
            return new String(crypt(Cipher.DECRYPT_MODE, nonce, aad(connectorId, name, origin), ciphertext, key),
                    StandardCharsets.UTF_8);
        }
        for (SecretKeySpec candidate : keys.values()) {
            try {
                return new String(crypt(Cipher.DECRYPT_MODE, nonce, aad(connectorId, name, origin), ciphertext, candidate),
                        StandardCharsets.UTF_8);
            } catch (IllegalStateException notThisKey) {
                // Следующий ключ: неподходящий отсекается тегом GCM
            }
        }
        throw new IllegalStateException("секрет коннектора не расшифрован: ни один настроенный ключ сейфа не подходит");
    }

    /** Какие секреты заданы для этого origin — только имена. */
    public Set<String> names(String connectorId, String origin) {
        return new TreeSet<>(jdbc.sql("SELECT name FROM connector_secrets WHERE connector_id = :id AND origin = :origin")
                .param("id", connectorId).param("origin", origin).query(String.class).list());
    }

    /** Секрет задан для этого origin — та же привязка, что у {@link #get} и {@link #names}. */
    public boolean exists(String connectorId, String name, String origin) {
        return jdbc.sql("SELECT count(*) FROM connector_secrets WHERE connector_id = :id AND name = :name AND origin = :origin")
                .param("id", connectorId).param("name", name).param("origin", origin)
                .query(Long.class).single() > 0;
    }

    /**
     * Секрет с таким именем задан для какого-то origin — чтобы отличить «секрет привязан к другому адресу»
     * от «секрет не задан вовсе». Значение здесь не читается.
     */
    public boolean existsElsewhere(String connectorId, String name) {
        return jdbc.sql("SELECT count(*) FROM connector_secrets WHERE connector_id = :id AND name = :name")
                .param("id", connectorId).param("name", name).query(Long.class).single() > 0;
    }

    public boolean delete(String connectorId, String name) {
        return jdbc.sql("DELETE FROM connector_secrets WHERE connector_id = :id AND name = :name")
                .param("id", connectorId).param("name", name).update() > 0;
    }

    private static byte[] crypt(int mode, byte[] nonce, byte[] aad, byte[] data, SecretKeySpec key) {
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(mode, key, new GCMParameterSpec(TAG_BITS, nonce));
            cipher.updateAAD(aad);
            return cipher.doFinal(data);
        } catch (GeneralSecurityException e) {
            // Подделанная строка или чужой мастер-ключ: секрет не расшифровывается — коннектор не вызывается
            throw new IllegalStateException("секрет коннектора не расшифрован", e);
        }
    }

    private void requireKey() {
        if (current == null) {
            throw new IllegalStateException("нет секрета connector_vault_key — секреты коннекторов недоступны");
        }
    }

    private static byte[] aad(String connectorId, String name, String origin) {
        return (connectorId + "\u0000" + name + "\u0000" + origin).getBytes(StandardCharsets.UTF_8);
    }

    /** Версия ключа — отпечаток самих байтов: по нему видно, каким ключом строка зашифрована, и он не даёт ключ. */
    static String keyId(byte[] raw) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(raw);
            return HexFormat.of().formatHex(digest).substring(0, KEY_ID_CHARS);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 недоступен", e);
        }
    }

    private static byte[] decode(String value) {
        byte[] bytes = Base64.getUrlDecoder().decode(value.replace('+', '-').replace('/', '_'));
        if (bytes.length != 32) {
            throw new IllegalStateException("connector_vault_key — 32 байта в base64url (bash deploy/dev-secrets.sh)");
        }
        return bytes;
    }
}
