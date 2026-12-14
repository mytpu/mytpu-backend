# Сервис «API авторизации» в мастере ключей, поля в ответе с выключением и иконки сервисов

## Зачем

В консоли («Мастер ключей» → «Доступ к сервисам») нет сервиса `api.tpu.ru` — владелец не видит
«API авторизации» и его полей. Поля ответа (`fields` из `/admin/api/catalog`) не показываются, и выключить
отдельное поле у ключа из консоли нельзя (шлюз это уже умеет). Иконки сервисов в мастере и «Интеграциях»
одинаковые: реальные id (`docs`, `rasp`, `connectors`, `example`) не попадают в маппинг → `plug` без цвета.

Итог: админ видит сервис `api.tpu.ru` и его инструмент `auth.user` с реальными полями, может выключить
ненужные поля для конкретного ключа.

## Критерии готовности (проверяемые)

- [ ] `GET /admin/api/catalog` отдаёт интеграцию `auth` («API авторизации», `api.tpu.ru`), scope `auth.read`,
      инструмент `auth.user`; `fields` — `user_id`, `lichnost_id`, ФИО (`lichnost.*`), `email` с классами.
- [ ] Мастер ключей: сервис `auth` с иконкой `shield` и синим тоном; под `auth.user` чипы «Поля в ответе:» —
      ФИО, почта (включение/выключение чипа пишет `{ "auth.user": ["email"] }` в `deniedFields` ключа).
- [ ] Изменение `deniedFields` в мастере сохраняется и действует: `PUT /admin/api/keys/{id}/permissions` → в
      ответе ключа изменился `deniedFields`; повторное открытие мастера показывает тот же набор полей.
- [ ] Сервисы `docs`, `rasp`, `connectors`, `example` (и `auth`) в «Мастер ключах» и «Интеграциях» имеют свою
      иконку и цвет из токенов; неизвестный id → `plug` + нейтральный тон, а не пустая плашка.
- [ ] Консоль: `ToolCatalogView.fields` и `deniedFields` в `NewKeyBody`/`PermissionsChangeBody`;
      `cd console && npx ng build` зелёный; демо-сборка показывает оба экрана.
- [ ] `bash .claude/verify.sh` зелёный; новый тест консоли/шлюза на `deniedFields` (см. ниже) проходит.
- Ключевой критерий парой: вызов `auth.user` с ключом, где `deniedFields={"auth.user":["email"]}` → в ответе нет
      почты, остальные поля есть / вызов `auth.user` без пользовательской сессии → `personal.user_required`.
- Тесты: `AuthUserToolTest` на реальную фикстуру `/v2/auth/user`; тест шлюза: `deniedFields` у ключа скрывает поле
      в ответе инструмента (если такого теста ещё нет); тест identity: общий эндпоинт отдаёт `{ownerId, accessToken}`
      по ключу и отказывает без ключа/сессии.

## Не входит (non-goals)

- `auth.oauth` и `PUT /auth/token` как инструменты — механика входа, агенту не нужна; в макете остаются
  как иллюстрация группы `auth`.
- Учебные данные (оценки, посещение, расписание) в этой спеке не переделываются: они уже за `academic-live`
  (`GET /app/academic/{grades,attendance,schedule}`, отдельный scope) и в каталоге интеграций не появляются.
  Показать их в мастере отдельными сервисами (как в макете: «Личный кабинет» с `lk.attendance`) — отдельная спека.
- Замена bearer-ключа консоли на серверную сессию (ключ админа виден в DevTools, `session.store.ts:31-43`,
  `auth.interceptor.ts:6-17`) — отдельная мера и строка в `docs/DECISIONS.md`.
- Показ полей в «Интеграциях» — только мастер ключей.

## Ограничения

- Безопасность/данные: `apikey` и приватный ключ подписи — только из секретов шлюза; токен пользователя не
  логируется и не возвращается инструментом. Поля `auth.user` — с `@Classified`: `user_id`/`lichnost_id` — `PUBLIC`,
  ФИО — `PERSONAL` + `INITIALS`, `email` — `SENSITIVE`; ответ — `ToolAnswer.personal(...)` с безопасной фразой.
- Архитектура: интеграция — пакет `integrations/auth/` (бин `Integration` + `Tool`), ядро шлюза не меняется
  (`docs/ADDING_API.md`). Профиль `auth-live` по образцу `academic-live`.
- Токен пользователя: владелец выбрал **общую дверь в identity** (14.12.2026) — новый эндпоинт
  `/internal/tpu/credentials` (ключ `tpu_credentials_key`, заголовок `X-MyTPU-Service-Key`, `identity.tpu-credentials-enabled`),
  тело `{ownerId, accessToken}`; старый `/internal/academic/credentials` оставляем совместимым (его вызовет
  `academic-live`, стенд уже на нём). Правка `identity` + строка в `docs/DECISIONS.md`.
- Поля с выключением: владелец выбрал выключать галочками (14.12.2026). Проверено: шлюз это **уже умеет** —
  `api_clients.denied_fields jsonb` (`V1__gateway.sql:35`), `ApiClient.deniedFields`, `CallerPolicy.deniedFields(tool)`,
  валидация `KeyRules.checkFields`, вычитание полей в `ToolExecutor:101,112`, админ-API `KeysAdminController`
  уже принимает `deniedFields` (`Map<String, Set<String>>`). Значит, меняется только консоль: модель и контролы.
- Контент: тексты — `console/src/i18n/ru.json` (ключ `mcp.wizard.fieldsLabel` есть, `ru.json:219`), цвета — из
  `console/src/theme/tokens.css`. Названия интеграции/scope/tool — в `messages.properties` и `descriptions.properties`.
- Внешние контракты: `/admin/api/catalog` не меняется (поля уже отдаются). `PUT /admin/api/keys/{id}/permissions`
  и `POST /admin/api/keys` уже принимают `deniedFields` — совместимо. Новое в `identity` — только новый эндпоинт.
- Контракт `api.tpu.ru` (живые ответы владельца, 14.12.2026):
  - `GET /v2/auth/user` (заголовки `apikey`, `Authorization: Bearer`) → `{user_id, lichnost_id,
    lichnost:{familiya, imya, otchestvo}, email, message, code}`. Полей `login`, `full_name` нет.
  - `GET /v2/client/student/attestation/journals?student_id&semester` → `data[]{subject{name, semester, position},
    checkpoints[]{number, scores[], summary{absence, lessons, hours}}}`.
  - `GET /v2/client/student/attestation/absence?student_id&semester` → `data[]{name, semester, checkpoint1_absence,
    checkpoint1_hours, checkpoint2_absence, checkpoint2_hours, absence, absence_all}`.
  - devdocs.tpu.ru публично описывает только `oauth.tpu.ru` (`/authorize`, `/access_token`, `/check-token`,
    `/user` с `user_id`, `lichnost_id`, `elements{familiya,imya,otchestvo}`, `full_name`, `email`, `login`);
    группы `/v2/auth` в публичной документации нет — она в закрытом кабинете. `oauth /user` и `api.tpu.ru /auth/user`
    — один пользователь, но разные наборы полей: в макете и инструменте берём поля `/v2/auth/user`.

## Пре-мортем

- Допущение о коде (проверено): `fields` в API есть, в `ToolCatalogView` консоли — нет; `services-tree` рисует
  `plug` всем; `integration-row` знает только 7 id; `deniedFields` уже проходит путь ключ→БД→политика→ответ
  (`ToolExecutor:101,112`); единственный источник токена — identity `/internal/academic/credentials`.
- Частичный сбой: api.tpu.ru 401/403 (токен истёк) → понятная ошибка `auth.token_expired`, не 500; таймаут 3 с,
  один повтор; пустой профиль → «профиль недоступен», поля не подставляются.
- Одновременность: два вызова `auth.user` не продлевают токен (только читают); переключение полей в мастере
  действует за ≤ 30 с (кэш), повторный `GET /admin/api/keys` видит новое состояние.
- Источник ожидаемых значений в тестах: живые ответы владельца (14.12.2026) и `TpuAcademicClientTest` (фикстура).
- Не заметит verify.sh: реальный вызов api.tpu.ru, вид чипов в тёмной теме и на 320 px, что маска не «съедает»
  публичные поля. Замечание по ходу: в наблюдаемом ответе `journals` в `summary` нет `score`/`limit` (только
  `absence`, `lessons`, `hours`) — контракт `academic-live` (`checkpointScore: /summary/score`) нужно сверить
  с реальными заполненными ведомостями отдельно.

## План

| # | Шаг | Файлы | Проверка |
|---|---|---|---|
| 1 | identity: общая дверь `/internal/tpu/credentials` + конфиг; старый путь как совместимый | `services/identity/.../TpuCredentialsController.java`, `IdentitySettings`, `application.yml`, тест `TpuCredentialsControllerTest` | `bash .claude/verify.sh`; тест: ключ+сессия → `{ownerId, accessToken}`, без ключа → 403 |
| 2 | Интеграция `auth`: бин, scope `auth.read`, профиль `auth-live`, секрет `tpu_auth_api_key`, сообщения | `.../gateway/integrations/auth/AuthIntegration.java`, `AuthProperties.java`, `messages.properties`, `descriptions.properties` | verify.sh; профиль → интеграция в `/admin/api/catalog` |
| 3 | Клиент `TpuAuthClient` (`apikey` + `Authorization`, 3 с, один повтор, без логов токена) и инструмент `auth.user` | `.../auth/TpuAuthClient.java`, `AuthUserTool.java`, `AuthUserData.java` | `AuthUserToolTest`: маска ФИО, `email` — `HIDE`, `user_id` на месте; тест «токен не в toString/логе» |
| 4 | Консоль: `fields` в `ToolCatalogView`, чипы с переключателями; `deniedFields` в `NewKeyBody`/`PermissionsChangeBody`; сборка тела | `console/.../key-wizard.model.ts`, `services-tree.component.{ts,html,css}`, `key-wizard.page.ts` | `npx ng build`; демо-скриншот: выключение «почта» уходит в `deniedFields` |
| 5 | Консоль: общая карта вида сервиса (id → иконка + тон) для мастера и «Интеграций»; `auth` → `shield`/синий | новый `console/src/app/ui/service-appearance.ts`, `services-tree.component.*`, `integration-row.component.ts`, `tokens.css` | `npx ng build`; скриншоты 1440 |
| 6 | Тесты шлюза на `deniedFields` (если нет) и документы: `DECISIONS.md`, `specs/README.md` | `services/gateway/.../runtime/*Test.java`, `docs/DECISIONS.md`, `specs/README.md` | verify.sh; строка решения читается |
| 7 | Макет: реальные поля `/v2/auth/user`, `lk.attendance` — **сделано 14.12.2026** (экраны 02, 04, 06 пересобраны; 04 — 1510 px, 06 — 1580 px) | `D:\design\mytpu\tools\data.py`, `console_keys.py`, `console_mcp2.py` | PNG `D:\design\mytpu\_shots\` |

## Сделано 14.12.2026 (ветка `feat/key-wizard-auth-service`)

- Шаг 1: `TpuCredentialsController` + `TpuCredentialsControllerTest` (3 теста зелёные), строка в `DECISIONS.md`.
- Шаги 2–3: `integrations/auth/` — `AuthIntegration` (`auth`, `auth.read`, секреты `tpu_auth_api_key`, `tpu_credentials_key`),
  `AuthUserTool` (`auth_user`, поля с `@Classified`), `TpuAuthClient`; `AuthUserToolTest` (3 теста зелёные).
  Токен берётся из сессии текущего HTTP-запроса (`Cookie __Host-mytpu_session` / `X-MyTPU-Session`) через
  `RequestContextHolder` — пока сессии в `/mcp` не подключены, инструмент работает только там, где сессия есть
  в запросе (dev-заголовки + cookie), иначе `UPSTREAM_UNAVAILABLE` с текстом про вход.
- Шаги 4–5: консоль — `fields` в модели, чипы «Поля в ответе:» с переключателями, `deniedFields` в телах ключа,
  `service-appearance.ts` (иконка+тон), `services-tree` и `integration-row` используют его; `npm run build` зелёный.
- Тесты identity+gateway — прогон всех тестов (см. handoff).

## Открытые вопросы

- Модель каталога для будущего: сервисы по группам API (`auth`, `student`, `rasp`) или по продуктам ТПУ
  (`Личный кабинет`, `Расписание`, `Moodle`)? Сейчас в макете смешано; в этой спеке не меняется.
- Кто наполняет `tpu_auth_api_key` на стенде — тот же `apikey` приложения, что у `academic-live` (одна активная
  версия платформы), или отдельная версия под новый сервис?
