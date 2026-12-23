# Учебные данные: отдельные поля `grades` и `absences`

Реализовано 16.12.2026; локальные проверки — в «Ходе работ», живая проверка на стенде остаётся открытой.

## Зачем

В «Интеграциях» у «Своих учебных данных» (`academic`) сейчас нет полей ответа: `AcademicMockIntegration.tools()`
пуст, а `academic_read` — инструмент уровня HTTP-запроса, которого нет в каталоге. Подпись интеграции в демо
смешивает две сущности: «Оценки и пропуски». В API и моке посещаемость называется `attendance`, а реальный метод
ТПУ `absence` отдаёт агрегаты пропусков по предметам без дат и статусов. Нужно развести оценки и пропуски на два
отдельных поля/ресурса — `grades` (успеваемость) и `absences` (пропуски), не смешивать их в одном ответе и
показать оба в «Интеграциях», сохранив старые маршруты.

## Критерии готовности (проверяемые)

- [x] В каталоге `GET /admin/api/catalog` у интеграции `academic` видны два отдельных поля/инструмента:
      `grades` и `absences`; в «Интеграциях» они показаны раздельно, подпись «Оценки и пропуски» больше не
      изображает одно общее поле.
- [x] Ответ на запрос `grades` содержит только оценки (строки `subject`, `score`, `maxScore`), ответ на запрос
      `absences` — только пропуски; в одном ответе нет одновременно и оценок, и пропусков.
- [x] `absences` строится по реальному `GET /v2/client/student/attestation/absence?...`: агрегаты по предмету
      (минимум `subject`, `absence`, `absenceAll`; детали по контрольным точкам — по ответу на открытый вопрос).
      Пустой `data` → успешный пустой список, не ошибка.
- [x] В контракте `tpu_academic_contract` появилась необязательная секция `absences`; старый контракт без неё
      остаётся валидным и даёт пустой список `absences`.
- [x] Старые маршруты и имена не сломаны: MCP `academic_read` с `schedule`/`attendance`/`grades`,
      `GET /app/academic/{resource}`, `GET /chat/academic/{resource}`, HTTP-маршрут веба и права ключей
      `academic.read` продолжают работать. Старый `attendance` не меняет форму ответа.
- [x] Демо-каталог показывает `grades`/`absences` без смешанной подписи; сборки `ng build` и
      `ng build --configuration demo` зелёные, тесты шлюза на эти сценарии зелёные.
- Ключевой критерий парой (проверено тестами): `resource=grades` → в ответе только оценки, `resource=absences` → только пропуски /
      запрос с неизвестным ресурсом или просьбой вернуть оба сразу → отказ (`invalid_arguments` / 400), не
      смешанный ответ.
- [x] Сохранена проверка сессии и приложения: чужой владелец, чужая сессия, без сессии — отказ, как сейчас.

## Не входит (non-goals)

- Изменение внешнего API ТПУ и новые запросы к нему; запись оценок/пропусков.
- Переименование или разделение scope `academic.read` и перевыпуск существующих ключей.
- Переделка расписания (`schedule`) и ежедневной посещаемости (`attendance`): они остаются как есть.
- Изменение экранов веба/Android вне поддержки старых маршрутов; новые интеграции и инструменты других сервисов.
- Полноценный массовый перенос данных на стенде и живая проверка на ВМ — отдельный хвост.

## Ограничения

- Безопасность/данные: ответы остаются персональными (`Cache-Control: no-store`), проверка пользовательской
  сессии и приложения сохраняется; новые поля — с `@Classified`, маски/политика выдачи — как у существующих
  учебных данных. Токены, сессии и значения полей не логируются.
- Архитектура: изменения в `services/gateway/src/main/java/org/mytpu/gateway/academic/`; переиспользуем
  `AcademicMcpTool`/`TpuAcademicClient`/`TpuAcademicContract`/`AcademicMockData`, новых «менеджеров» не вводим.
  Если для полей нужен инструмент каталога — это обычный `Tool` с `ToolDescriptor` и выходной записью с
  `@Classified`; решение записать в `docs/DECISIONS.md`.
- Контент: тексты — `services/gateway/src/main/resources/messages.properties` и `console/src/i18n/ru.json`;
  демо-данные — `console/src/app/core/demo/demo-fixtures-*.ts`.
- Внешние контракты:
  - `academic_read`: в enum ресурсов добавляется `absences`; `attendance` остаётся для совместимости.
  - `GET /app/academic/{resource}` и `GET /chat/academic/{resource}`: новый ресурс `absences`; старые пути не
    удаляются.
  - `/admin/api/catalog`: у интеграции `academic` появляются отдельные поля/инструменты `grades` и `absences`;
    `ToolView`/`IntegrationView` меняются только добавлением данных.
  - `tpu_academic_contract`: новая необязательная секция `absences`; старые конфиги валидны.
  - Затрагивает веб-демо и Android только как потребителей старых маршрутов — их не ломаем.

## Пре-мортем

- Допущение о коде (проверено чтением):
  - `AcademicMockData.RESOURCES` = `schedule`, `attendance`, `grades`; `absences` нет.
  - `TpuAcademicClient.PATHS`: `grades` → `/client/student/attestation/journals`, `attendance` →
    `/client/student/attestation/absence`; для `absence` уже ходим, но отдаём только `attendance`-схему
    (`date`/`subject`/`status`) или пустой список в режиме `empty`.
  - `TpuAcademicContract` знает `attendance` (`fields`/`empty`) и `grades` (`tpu_checkpoints`/`fields`);
    секции `absences` нет.
  - `AcademicMockIntegration.tools()` пуст; `academic_read` реализует `McpRequestTool` и в `ToolRegistry` не
    попадает, поэтому `CatalogAdminController` не может показать его поля.
  - Консоль показывает поля только из `ToolView.outputFields` (`tool-row.component.ts`); в демо-фикстуре
    `academic` — `tools: []`, описание scope «Оценки и пропуски».
  - По живым ответам (записано в `specs/key-wizard-auth-service/spec.md`): `journals` →
    `data[]{subject{name, semester, position}, checkpoints[]{number, scores[], summary{absence, lessons, hours}}}`;
    `absence` → `data[]{name, semester, checkpoint1_absence, checkpoint1_hours, checkpoint2_absence,
    checkpoint2_hours, absence, absence_all}`. В наблюдаемом `journals` в `summary` нет `score`/`limit` —
    контракт `tpu_checkpoints` (`checkpointScore: /summary/score`) нужно сверить на заполненных ведомостях.
- Частичный сбой: секция `absences` не настроена или `data` пуст → пустой список; нет обязательного поля в
  настроенной секции → штатная ошибка источника (`unavailable`/503), не 500; отсутствие сессии/приложения →
  401/403 как сейчас; сбой identity → `identity_unavailable`.
- Одновременность: новых записей в БД нет; каталог кэшируется на 30 с, поля появятся после обновления каталога;
  повторные запросы идемпотентны.
- Источник ожидаемых значений в тестах: живые ответы ТПУ из `specs/key-wizard-auth-service/spec.md` (14.12.2026),
  фикстуры `TpuAcademicClientTest`, `AcademicMockControllerTest`; реальные ведомости для `score`/`limit`
  подтвердить отдельно.
- Не заметит verify.sh: фактическая форма `journals`/`absence` на стенде (особенно `score`/`limit`),
  отображение чипов в светлой/тёмной теме и на узком экране, совместимость веб-демо/Android, состав данных в
  демо-режиме. Проверить вручную в `start:demo` и на стенде.

## План (выполнен)

| # | Шаг | Файлы | Проверка |
|---|---|---|---|
| 1 ✅ | Решить вопросы 1–5; зафиксировать имена и форму ответа | эта спека, `docs/DECISIONS.md` | решения ниже |
| 2 ✅ | Добавить контракт и мок `absences`: необязательная секция `absences`, поля агрегатов, проверка схемы; старые `attendance`/`grades` не менять | `TpuAcademicContract.java`, `AcademicMockData.java`, `AcademicFixtureSchema.java`, `resources/academic/mock-students.json`, тесты | targeted-тесты gateway: `absences` по фикстуре; старый контракт без секции — пустой список; `attendance` прежний |
| 3 ✅ | Отдать `absences` в выдаче: MCP `academic_read`, `GET /app/academic/{resource}`, `GET /chat/academic/{resource}`; старые имена — без изменений; новые инструменты не заводились | `TpuAcademicClient.java`, `AcademicMcpTool.java` (без правок), контроллеры (без правок), `AcademicMockIntegration.java` | targeted-тесты: `grades` и `absences` раздельны, неизвестный ресурс отклонён, старые маршруты работают |
| 4 ✅ | Консоль: поля интеграции `outputFields` в каталоге и чипы в строке интеграции; демо-фикстуры и подписи | `CatalogAdminController.java`, `shared/tool-api/.../Integration.java`, `console/.../integrations.model.ts`, `integration-row.component.ts`, `integrations-tree.component.ts`, `demo-fixtures-catalog.ts`, `demo-fixtures-mcp.ts` | `npx ng build`, `npx ng build --configuration demo`; ручной взгляд в `start:demo` остаётся |
| 5 ✅ | Документация и проводка: пример контракта с `absences`, README, `docs/DECISIONS.md`, `specs/README.md` | `deploy/tpu-server/README.md`, `docs/DECISIONS.md`, эта спека, `specs/README.md` | проверка контракта/README, `check_vault` при обновлении базы |
| 6 ✅ | Полная проверка и регрессия | — | `mvn -B -ntp verify` (JDK 25) в worktree — BUILD SUCCESS; `ng build` и `ng build --configuration demo` — exit 0; строка в handoff/Current-State — отдельно |

## Решения по открытым вопросам (16.12.2026)

1. **Поля в «Интеграциях».** Показываем `grades` и `absences` отдельными полями интеграции (`Integration.fields()` →
   `IntegrationView.outputFields`); консоль рисует их чипами в строке интеграции. Новых исполняемых инструментов и
   изменений `academic_read` нет: оценки и пропуски остаются раздельными ресурсами запроса.
2. **`absences` vs `attendance`.** `absences` — новый ресурс с агрегатами ТПУ по предметам (`name`, `absence`,
   `absence_all`). Старый `attendance` остаётся без изменения формы ответа и продолжает работать.
3. **Состав полей `absences`.** Минимальный набор: `subject`, `absence`, `absenceAll`. Детали по контрольным точкам
   (`checkpoint1_*`, `checkpoint2_*`, `semester`) не включены; при необходимости добавляются селекторами контракта.
4. **Оценки из `journals`.** Оставляем текущую схему `tpu_checkpoints` (`checkpointScore`/`checkpointLimit` из
   `summary`); подтверждение реальных `score`/`limit` на заполненной ведомости остаётся задачей стенда.
5. **Scope.** Остаётся один `academic.read`; существующие ключи и права не меняются.

## Ход работ

- 16.12.2026 — реализованы `absences` в gateway (контракт, мок, схема, фикстура, MCP/HTTP-выдача) и отдельные поля
  интеграции `academic` в каталоге/консоли; документация обновлена. Targeted-тесты gateway:
  `AcademicCatalogTest` (1), `AcademicMockControllerTest` (6), `TpuAcademicClientTest` (5), `AuthUserCatalogTest` (1) —
  13/13 зелёные. `ng build` и `ng build --configuration demo` — exit 0 (прежние предупреждения).
- Полный `mvn -B -ntp verify` (JDK 25) в worktree — BUILD SUCCESS; все модули зелёные.
- Не проверено вручную/на стенде: чипы полей в `start:demo` (светлая/тёмная тема), форма реального `absence` и
  `score`/`limit` в живом `journals`, выкладка релиза.

## Продолжение (18.12.2026): вид дисциплины в оценках

- В ответ `grades` добавлено необязательное поле `kind` — вид дисциплины из `subject.position` живого
  `journals`. В режиме `tpu_checkpoints` селектор `grades.fields.kind` необязателен: если его нет,
  путь выводится из селектора `subject` заменой `/name` на `/position` (для живого контракта —
  `/subject/position`). В режиме `fields` селектор `grades.fields.kind` тоже необязателен.
- Старые контракты без `kind` остаются валидными: поле просто не появляется в ответе. Мок
  `academic/mock-students.json` дополнен `kind` («Экзамен», «Зачёт»).
- Проверено: `mvn -pl services/gateway -am test -Dtest=TpuAcademicClientTest,AcademicMockControllerTest` —
  11 тестов, 0 ошибок; живой ответ с `subject.position` и контракт без селектора `kind` покрыты.
- Проверено на реальном запросе 18.12.2026: `subject.position` — **число** (8, 12, 15, 23, 25, 26,
  48–52), это позиция дисциплины в учебном плане, а не вид контроля. Поэтому шлюз переносит в `kind`
  только текстовые значения; для конвертации «зачёт/экзамен» нужно другое поле API (в `journals` его
  пока не нашли — нужен полный JSON ответа/схема). `checkpoints[].scores` в ответе пустой,
  `summary` содержит только `absence/lessons/hours`, без `score/limit`.

## Продолжение (18.12.2026, заход 6): недели расписания и вид контроля из плана

- [x] `GET /app/academic/schedule` (и dev-маршрут) принимает необязательный `?date=YYYY-MM-DD`;
      дата нормализуется к понедельнику, без даты берётся текущая неделя. Для `/rasp/event`
      передаются `date_start`/`date_end`, для `/client/rasp/event/list` — ещё `request`/`sig`.
      Другие query-параметры и `date` на прочих ресурсах отклоняются с 400 `invalid_arguments`.
- [x] MCP `academic_read` в mock-профиле принимает необязательный `date` только для `schedule`
      (dev-прокси веба передаёт его в аргументах и проверяет формат/наличие даты).
- [x] `profile.planId` (по умолчанию `/data/studies/0/gruppa/plan_id`) → публичный план
      `UPContentBySemestr/<plan_id>`; кэш по `plan_id` 12 часов, ошибка плана не ломает ответ.
      `attestEkz` → «Экзамен», `attestZach` с `*` → «Дифференцированный зачёт», без `*` → «Зачёт»
      (приоритет у экзамена). `*` подтверждена примечанием плана.
- [x] `kind` проставляется в `grades` по имени и семестру `journals` и в `absences` по имени и
      текущему семестру `info-study`; текстовый `grades.fields.kind` из API важнее плана.
- [x] Веб: недели расписания запрашивают `?date=<понедельник>`, подпись «по сетке текущей недели»
      убрана; «Посещения» — аккордеон, вид контроля показан рядом с предметом в обеих вкладках.
- Проверки: gateway `TpuAcademicClientTest` (8) + `AcademicMockControllerTest` (6) — зелёные;
      веб `build`, `lint`, тесты (23, запуск `node --test --test-isolation=none` из-за песочницы
      Windows) — зелёные; Chrome 1440×950 и 390×844 — аккордеон/метки без переполнения,
      запросы недели `?date=2026-12-14` → `?date=2026-12-21`.
- Не проверено на живом токене: принимает ли `/rasp/event` диапазон дат и приходит ли `plan_id`
      в реальном `info-study` (по нему есть только наблюдение 18.12).

## Продолжение (18.12.2026, заход 12): план ТПУ не успевал загрузиться

- Причина «вид контроля не показывается» и «оценки долго грузятся»: публичный план
  `https://up.tpu.ru/up-viewer/ru/rs/up/UPContentBySemestr/32865` отвечает 3,6–4,3 с
  (проверено с ПК и из сети ТПУ), а `AcademicJsonTransport` обрывал любой запрос через 3 с.
  `planKinds` ловил ошибку и возвращал пустую карту, а `Caffeine` не кэширует `null` — поэтому
  каждый запрос `grades`/`absences` заново ждал таймаут и оставался без `kind`.
- [x] План загружается с отдельным таймаутом `mytpu.gateway.academic.plan-timeout-ms`
      (8000 мс) и параллельно с ведомостью; неудачная загрузка запоминается на 5 минут
      (`planFailures`), успешная — на 10 дней.
- [x] Тесты: `TpuAcademicClientTest` (11, в т. ч. неповторение неудачной загрузки плана),
      `TpuAcademicClientWiringTest` (2) — зелёные.
- [ ] Проверить на стенде после релиза: вид контроля у дисциплин, чьи имена есть в плане группы;
      языковые элективы, которых нет в плане группы (32865), останутся без `kind`, пока
      `info-study` не даст индивидуальный план или `journals` — вид контроля.

## Продолжение (23.12.2026): запасное расписание недели и путь преподавателя

- [x] При `?date=` `/rasp/event` получает только `date_start`/`date_end`; `request`/`sig`
      передаются лишь в `/client/rasp/event/list`. Даты проверяются по сырому ответу до проекции.
- [x] Если событий выбранной недели в `/rasp/event` нет (пусто или другая неделя), а в профиле
      задан `scheduleRequest`, один раз запрашивается `/client/rasp/event/list`; массив списка
      берётся по `schedule.listItems` (по умолчанию `/data`), без него остаётся исходный ответ.
- [x] Без `studentId`/`semester` (преподаватель) `grades` возвращают пустой массив, расписание
      по-прежнему доступно.
- [x] `TpuAcademicClientTest` (15) скомпилирован и прогнан на JDK 25 через JUnit Launcher — зелёный.
- [ ] Live-curl с токеном: подтвердить, что `/rasp/event` игнорирует даты и `/client/rasp/event/list`
      отвечает на `request`/`sig`; после этого проверить стенд и контракт с `scheduleRequest`.
