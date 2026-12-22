# Реальные оценки и посещения (`get-disciplines` + `get-discipline-detail`)

Статус: **утверждена (2026-12-22)**.

## Решения владельца (22.12.2026)

1. Вкладки остаются две существующие: **«Оценки»** (`/academics?tab=grades`) и **«Посещения»** (`/academics?tab=absences`). Новой вкладки «Предметы» не делаем.
2. При открытии «Учёбы» загружаем список дисциплин и `get-discipline-detail` **сразу по всем предметам** (одним запросом `GET /app/academic/disciplines` к шлюзу, внутри шлюза — параллельно с кэшем 60 с и лимитом одновременных запросов).
3. **Вкладка «Оценки»** (без пропусков!): название, тип зачёта (`kind`), зачётные единицы (`credits`), балл/оценка; в раскрытой строке — 3 сводки (`Текущая`, `Рубежная`, `Итоговая`, кроме пустых `0/0/0`) и таблица `graded_activities`.
4. **Вкладка «Посещения»**: вместо `/attestation/absence` используем `missedContactHours` из `get-discipline-detail` вместе с `classroomHours` и типом зачёта (`kind`) из `get-disciplines`.
5. **Тип зачёта согласован между бэком и вебом**: `"Зачет"` → `"Зачёт"`, `"Дифференцированный зачет"` → `"Дифференцированный зачёт"`, `"Экзамен"` → `"Экзамен"` (как в `TpuStudyPlan` и `gradeConversion.ts`).
6. **Android** — отдельным PR.

## Критерии приёмки

1. `GET /app/academic/disciplines` возвращает `{source: "tpu", items: [...]}` с полями: `disciplineId`, `name`, `assessmentTypeId`, `kind?` (нормализован с `ё`), `totalHours`, `classroomHours`, `credits`, `score?`, `gradeTitle?`, `literaTitle?`, `assessmentDate?`, `detail?`.
2. `detail` грузится параллельно на виртуальных потоках (семафор 6, дедлайн 12 с, кэш Caffeine 60 с на ключ `owner:studentId:groupId:semester:disciplineId:assessmentTypeId`). Сбой одной дисциплины не роняет весь список — у неё просто не будет `detail`.
3. `GET /app/academic/discipline?disciplineId={id}&assessmentTypeId={id}` остаётся доступным (для повторной загрузки строки и будущего Android).
4. Без сессии → `401`; невалидные ID или лишние параметры → `400`; `Cache-Control: no-store`.
5. Старые ресурсы `schedule`, `attendance`, `grades`, `absences` и их схемы не ломаются.
6. Веб делает один запрос `GET /api/ai/academic/disciplines` при открытии «Учёбы» и использует данные сразу для обеих вкладок; при `404` на старом бэке откатывается на `/grades` и `/absences`.

## Подтверждено на живом `api.tpu.ru` (22.12.2026)

- Оба метода (`get-disciplines` и `get-discipline-detail`) возвращают **HTTP 200** через query (`apiKey` + `access_token`).
- `student_id`, `group_id` (`/data/studies/0/gruppa/id`), `semester` берутся из `/v2/student/info-study`.
- `score` бывает дробным (`6.5`) и `null`; даты мероприятий — `DD.MM.YYYY` или `null`.
