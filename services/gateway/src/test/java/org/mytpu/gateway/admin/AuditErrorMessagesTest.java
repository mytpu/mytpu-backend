package org.mytpu.gateway.admin;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.ResourceBundle;

import org.junit.jupiter.api.Test;
import org.mytpu.tool.api.ErrorCode;

/**
 * Журнал консоли показывает человеческий текст ошибки из {@code audit.error.*}. Если для нового кода
 * текста нет, администратор увидит служебный ключ — этот тест ловит такую дыру заранее.
 */
class AuditErrorMessagesTest {

    @Test
    void everyErrorCodeHasAuditText() {
        ResourceBundle bundle = ResourceBundle.getBundle("messages", Locale.forLanguageTag("ru"));
        for (ErrorCode code : ErrorCode.values()) {
            String key = "audit.error." + code.code();
            assertTrue(bundle.containsKey(key), () -> "нет текста для журнала: " + key);
        }
    }
}
