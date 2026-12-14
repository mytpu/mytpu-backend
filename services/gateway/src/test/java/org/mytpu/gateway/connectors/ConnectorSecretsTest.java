package org.mytpu.gateway.connectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Ключ сейфа версионируется: секрет, записанный старым ключом, читается после ротации, пока старый ключ
 * передан в {@code connector_vault_key_old}. Проверяется расшифровка строки — та часть, где ошибка означала бы
 * потерю всех сохранённых секретов.
 */
class ConnectorSecretsTest {
    private static final String CONNECTOR = "rasp";
    private static final String SECRET = "client_secret";
    private static final String ORIGIN = "https://api.tpu.ru";

    private final SecureRandom random = new SecureRandom();

    @Test
    void readsSecretWrittenByRotatedKey() throws Exception {
        byte[] old = randomKey();
        byte[] fresh = randomKey();
        byte[] nonce = randomNonce();
        byte[] ciphertext = seal(old, nonce);

        ConnectorSecrets secrets = new ConnectorSecrets(mock(JdbcClient.class), base64(fresh), base64(old));

        assertThat(secrets.currentKeyId()).isEqualTo(ConnectorSecrets.keyId(fresh));
        assertThat(secrets.decrypt(CONNECTOR, SECRET, ORIGIN, nonce, ciphertext, ConnectorSecrets.keyId(old)))
                .isEqualTo("s3cret");
    }

    @Test
    void readsRowSavedBeforeVersioning() throws Exception {
        byte[] old = randomKey();
        byte[] fresh = randomKey();
        byte[] nonce = randomNonce();
        byte[] ciphertext = seal(old, nonce);

        ConnectorSecrets secrets = new ConnectorSecrets(mock(JdbcClient.class), base64(fresh), base64(old));

        assertThat(secrets.decrypt(CONNECTOR, SECRET, ORIGIN, nonce, ciphertext, ""))
                .isEqualTo("s3cret");
        assertThat(secrets.decrypt(CONNECTOR, SECRET, ORIGIN, nonce, ciphertext, null))
                .isEqualTo("s3cret");
    }

    @Test
    void failsWhenNoConfiguredKeyFits() throws Exception {
        byte[] lost = randomKey();
        byte[] fresh = randomKey();
        byte[] nonce = randomNonce();
        byte[] ciphertext = seal(lost, nonce);

        ConnectorSecrets secrets = new ConnectorSecrets(mock(JdbcClient.class), base64(fresh), "");

        assertThatThrownBy(() -> secrets.decrypt(CONNECTOR, SECRET, ORIGIN, nonce, ciphertext, ConnectorSecrets.keyId(lost)))
                .isInstanceOf(IllegalStateException.class);
    }

    // AAD связывает строку с коннектором, именем секрета и адресом: секрет не отдать по другому адресу
    @Test
    void refusesRowOfAnotherOrigin() throws Exception {
        byte[] key = randomKey();
        byte[] nonce = randomNonce();
        byte[] ciphertext = seal(key, nonce);

        ConnectorSecrets secrets = new ConnectorSecrets(mock(JdbcClient.class), base64(key), "");

        assertThatThrownBy(() -> secrets.decrypt(CONNECTOR, SECRET, "https://evil.example.org", nonce, ciphertext,
                ConnectorSecrets.keyId(key)))
                .isInstanceOf(IllegalStateException.class);
    }

    private byte[] randomKey() {
        byte[] raw = new byte[32];
        random.nextBytes(raw);
        return raw;
    }

    private byte[] randomNonce() {
        byte[] nonce = new byte[12];
        random.nextBytes(nonce);
        return nonce;
    }

    private byte[] seal(byte[] raw, byte[] nonce) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(raw, "AES"), new GCMParameterSpec(128, nonce));
        cipher.updateAAD((CONNECTOR + "\u0000" + SECRET + "\u0000" + ORIGIN).getBytes(StandardCharsets.UTF_8));
        return cipher.doFinal("s3cret".getBytes(StandardCharsets.UTF_8));
    }

    private static String base64(byte[] raw) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
    }
}
