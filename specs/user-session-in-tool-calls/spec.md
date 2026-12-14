# Пользователь по сессии в вызовах инструментов шлюза

## Зачем

Личные инструменты (например `auth_user` — ФИО/почта вошедшего через ТПУ) требуют пользователя в контексте
вызова (`AccessCheck`: `personal.user_required`). Сейчас `/mcp` и `/chat/tools` передают `userId = null`
(`ApiKeyCallerResolver`, `ChatToolsController`) — личные данные не отдаются никому, кроме dev-заголовков.

## Критерии готовности (проверяемые)

- [ ] Запрос к `/mcp` с мастер-ключом и сессией пользователя (cookie `__Host-mytpu_session` или заголовок
      `X-MyTPU-Session`) получает `CallContext.userId` из identity `/api/auth/session`; без сессии/при ошибке
      identity — вызов как раньше, `userId = null`, без 500.
- [ ] `/chat/tools` делает то же.
- [ ] Личный инструмент (`auth_user`) с сессией проходит `AccessCheck` и отвечает по правилам личных данных;
      без сессии — `personal.user_required`.
- [ ] Сессия не логируется; новый тест `UserSessionTest` (cookie, заголовок, нет сессии, 401 identity, мусорный токен).
- Ключевой критерий парой: `X-MyTPU-Session: <43 символа>` + ключ → identity вызван, `userId` в контексте /
      без сессии → identity не вызывается, `userId = null`.
- `bash .claude/verify.sh` (или `mvn -pl services/identity,services/gateway -am test`) зелёный; консоль не меняется.

## Не входит (non-goals)

- Согласия/доверие (`CallContext.trust`, consents) не меняются — режим выдачи решает `PersonalDataFilter` как раньше.
- Привязка мастер-ключа к владельцу-пользователю (ключ остаётся общим), DPoP/JWT агента — отдельно.
- UI: новых экранов нет.

## Ограничения

- Безопасность: сессия принимается только в запросе, уже прошедшем проверку мастер-ключа; токен сессии
  не попадает в лог/ошибки; проверка идёт по HTTPS к `GATEWAY_IDENTITY_URL` (если адрес пуст — сессии выключены).
- Архитектура: новый компонент `access/UserSession` (по образцу `AcademicSession.sessionHeaders`),
  правка `ApiKeyCallerResolver` и `ChatToolsController`. Ядро каталога/исполнителя не трогаем.
- Внешние контракты: новых эндпоинтов и полей нет; identity `/api/auth/session` уже существует.

## Пре-мортем

- Допущение о коде (проверено): `ApiKeyCallerResolver` строит контекст без пользователя; `ChatToolsController`
  — тоже; identity `/session` отдаёт `{id, applicationId}` по cookie/Bearer.
- Частичный сбой: identity недоступна/401 → пустой пользователь, вызов идёт как раньше (личный инструмент
  отклонит `personal.user_required`).
- Одновременность: два вызова одного пользователя ничего не делят (только чтение сессии и токена).
- Источник ожидаемых значений в тестах: `AuthController` (`/session` → `Subject(id, applicationId)`) и
  `AcademicSessionTest`.

## План

| # | Шаг | Файлы | Проверка |
|---|---|---|---|
| 1 | `UserSession` — резолв пользователя по cookie/`X-MyTPU-Session` через identity | `services/gateway/.../access/UserSession.java` | `UserSessionTest` (5 случаев) |
| 2 | Подключить в `/mcp` и `/chat/tools` | `ApiKeyCallerResolver.java`, `ChatToolsController.java` | тесты шлюза; `userId` в контексте |
| 3 | Документы: `DECISIONS.md`, `specs/README.md` | те же | чтение |

## Открытые вопросы

- Нет.
