-- Версия мастер-ключа сейфа: ротация connector_vault_key больше не делает сохранённые секреты нечитаемыми.
-- Пустая версия — строка сохранена до версионирования: такие читаются перебором настроенных ключей
-- (connector_vault_key и connector_vault_key_old), а запись всегда идёт текущим ключом.
ALTER TABLE connector_secrets ADD COLUMN key_id text NOT NULL DEFAULT '';
