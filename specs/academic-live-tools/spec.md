# Учебные инструменты academic-live и журналы без исчезновения строк

## Зачем

Владелец (18.12.2026) попросил добавить в профиль `academic-live` два отдельных Tool — `academic_grades` и
`academic_absences` — и перестать прятать строки журналов консоли при смене периода или фильтра. Веб-приложению
«Мой ТПУ» нужны skeleton-плейсхолдеры вместо текста «Загружаем…» и пустого места.

## Критерии готовности (проверяемые)

- [x] В профиле `academic-live` в `ToolRegistry` есть `academic_grades` и `academic_absences`: scope
      `academic.read`, kind `read`, sensitivity `personal`; видны в `GET /admin/api/catalog` и мастере ключей;
      их поля (`@Classified`) видны в каталоге.
- [x] Вызов инструмента с действующей сессией пользователя возвращает оценки (`subject`, `score?`, `maxScore?`,
      `kind?`) или пропуски (`subject`, `absence`, `absenceAll`, `kind?`) и нормальный ответ по правилам личных
      данных; без сессии — понятная ошибка (`session_required`), не 500.
- [x] Запрос пользователя в `ToolExecutor` пробрасывается в виртуальный поток вызова инструмента
      (`RequestContextHolder`), иначе `auth_user` и новые учебные инструменты теряют сессию; после вызова
      атрибуты потока сбрасываются.
- [x] Веб-маршрут `GET /app/academic/{resource}` и mock-профиль (`academic_read`) не ломаются; старые ключи и
      scope не меняются.
- [x] Журналы консоли («Журнал действий» и «Журнал вызовов»): при смене периода/фильтра прежние строки остаются
      до прихода новой выборки; skeleton — только на первой загрузке, когда строк ещё нет; ошибка обновления
      видна, строки не исчезают; пустое состояние — после загрузки и при 0 строк; есть `aria-busy` и статус.
- [x] Веб «Мой ТПУ»: все асинхронные блоки при загрузке показывают skeleton в стиле существующего `Skeleton`,
      без текста «Загружаем…» и без скачков вёрстки; сохранены `aria-busy`/`role=status`.
- [x] Проверки: gateway `mvn -pl services/gateway -am test` (JDK 25); console `npx ng build` и
      `npx ng build --configuration demo` (exit 0); web `npm run build`, `npm run lint`, тесты; CDP-скриншоты.

## Не входит (non-goals)

- Передача пользовательской сессии из веба через assistant в gateway для чата — отдельная задача.
- Новые HTTP-эндпоинты: web-маршрут `/app/academic/{resource}` остаётся прежним.
- Изменение модели согласий и режимов выдачи личных данных.
- Изменение старых ключей и scope.

## Ограничения

- Безопасность: сессия и токен не логируются; личные поля размечены `@Classified`; ошибки без сырых текстов
  внешних сервисов.
- Архитектура: инструменты живут в `services/gateway/.../academic` и отдаются интеграцией `AcademicMockIntegration`
  в live-профиле; mock-профиль сохраняет request-level `academic_read`.
- Внешние контракты: имена инструментов `academic_grades`, `academic_absences`; поля ответа — как в критериях.

## Пре-мортем

- Допущение о коде (проверено): `ToolExecutor.invoke` запускает `tool.call` в
  `Executors.newVirtualThreadPerTaskExecutor()` без проброса `RequestContextHolder`; `TpuAuthClient` и
  `TpuAcademicClient.read` берут текущий `HttpServletRequest` из `RequestContextHolder`.
- Частичный сбой: identity/ТПУ недоступны → `ToolException` с кодом `UPSTREAM_UNAVAILABLE`/`UPSTREAM_TIMEOUT`
  и понятным текстом; без сессии — `session_required` (403/ошибка инструмента, не 500).
- Одновременность: каждому вызову — свой виртуальный поток со своим `RequestAttributes`; сброс в `finally`.
- Источник ожидаемых значений: `AcademicMockData.Answer.items()` (JSON-строки `grades`/`absences`),
  `AcademicSession.Failure` — коды ошибок, `PersonalDisclosure` — правила выдачи.

## План

| # | Шаг | Файлы | Проверка |
|---|---|---|---|
| 1 | `AcademicGradesTool`, `AcademicAbsencesTool`, общий разбор ошибок/запроса; подключить в live-интеграции | `services/gateway/.../academic/Academic*Tool.java`, `AcademicMockIntegration.java`, `messages.properties`, `tools/descriptions.properties` | `AcademicLiveToolsTest`, `AcademicLiveCatalogTest` |
| 2 | Проброс `RequestContextHolder` в `ToolExecutor.invoke` | `services/gateway/.../runtime/ToolExecutor.java` | `ToolExecutorTest` |
| 3 | Журналы консоли: skeleton только при пустых строках, статус и ошибка при обновлении | `console/.../audit/audit.page.*`, `console/.../audit/admin-audit.page.*`, `ru.json` | `ng build`, `ng build --configuration demo` |
| 4 | Skeleton-плейсхолдеры веба | `src/auth/SessionGate.tsx`, `NotificationsDrawer.tsx`, `ScheduleCalendar.tsx`, `TpuSearch.tsx`, `ServicesPage.tsx`, `CampusMapPage.tsx`, `CampusMapScene.tsx`, `CampusMapDialog.tsx` | `npm run build`, `npm run lint`, тесты, CDP |
| 5 | Документы и отметка о выполнении | `docs/DECISIONS.md`, `specs/README.md` | чтение |

## Открытые вопросы

- Нужен ли проброс пользовательской сессии из веба через assistant в gateway для чата с новыми инструментами —
  не входит в эту итерацию (см. handoff 18.12).
