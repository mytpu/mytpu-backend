# Секреты

Секреты — отдельные файлы в `deploy/secrets/` (каталог в `.gitignore`), в контейнерах — `/run/secrets/<имя>`.
Переменные окружения для секретов не используем: их видно в `docker inspect` и `/proc/<pid>/environ` (`docs/SECURITY.md`, раздел 3).

Для локального стенда: `bash deploy/dev-secrets.sh` — создаст недостающие файлы со случайными значениями.

| Файл | Кто читает | Что это |
|---|---|---|
| `pg_superuser_password` | postgres | пароль суперпользователя (нужен только при первом запуске) |
| `gateway_db_password` | postgres, gateway | пароль пользователя `gateway` к БД `gateway` |
| `rag_db_password` | postgres, rag | пароль пользователя `rag` к БД `rag` |
| `assistant_db_password` | postgres, assistant | пароль пользователя `assistant` к БД `assistant` |
| `rag_internal_key` | gateway, rag | сервисный ключ gateway → rag (`POST /internal/search`) |
| `gateway_audit_key` | gateway | ключ HMAC для отпечатков аргументов в журнале `gateway.audit` (без него шлюз не стартует) |
| `connector_vault_key` | gateway | мастер-ключ сейфа секретов коннекторов (AES-256-GCM, 32 байта base64url); без него секреты коннекторам не задать |
| `rag_admin_key` | gateway, rag | сервисный ключ консоли gateway → rag (`/admin/…`), отличный от `rag_internal_key` |
| `assistant_admin_key` | gateway, assistant | сервисный ключ консоли gateway → assistant (`/admin/…`); пустой — API замера отвечает 503 |
| `ml_api_key` | assistant | ключ assistant → ml-server (`ML_API_KEY` ml-server) |
| `key_alert_webhook` | gateway | HTTPS-адрес вебхука оповещений (пусто — оповещения выключены, не коммитить) |
