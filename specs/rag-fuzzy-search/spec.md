# RAG — нечёткий полнотекст (pg_trgm): опечатки и незавершённые слова

## Зачем

Стеммер `russian` в `tsvector` ловит только точные словоформы. Запросы с опечаткой («расписанние»),
незавершённым словом или приставкой («справк», «отчисл», «стипендя») не находят документов: в
текстовой ветке 0 совпадений, а вектор на коротком/редком слове слабый — итог «не нашлось».
Нужно добавить к лексической ветке нечёткое совпадение через `pg_trgm` (триграммы, GIN), не меняя
векторную часть, модель и пороги «нашлось» по вектору.

План и мотивация — [HANDOFF-2026-12-23-rag-fuzzy.md](../../../HANDOFF-2026-12-23-rag-fuzzy.md).

## Критерии готовности

- [x] Миграция `V5__trgm.sql` создаёт `pg_trgm` и GIN-индекс триграмм на `chunks.text.lower(text)`
      (миграции применяются на БД rag: `01-databases.sh` и `V1__init.sql` ставят `vector`).
- [x] Полнотекстовая ветка: точное `tsv @@ to_tsquery` **или** нечёткое совпадение слова с куском текста
      (`word_similarity(word, text_lower) ≥ 0.45` через оператор `w <% lower(c.text)` и
      `SET LOCAL pg_trgm.word_similarity_threshold`), нечёткая часть ограничена `:fuzzyPool`.
- [x] `found` считается только по порогам векторного сходства: текстовые ветки (`tsv @@` и `word_similarity`)
      возвращают кандидатов, но не принуждают «нашлось» (исправлено 23.12 после замера: 8 ложных «нашёл» из 46).
- [x] Отбор пула учитывает фильтр `d.status='active' AND d.access = ANY(:access)` и в нечёткой ветке.
- [x] Пороги вектора (`minSimilarity`, `softSimilarity`, `minMargin`) не меняются; `trgm` включён
      настройкой `mytpu.rag.search.fuzzy-enabled` (по умолчанию `true`) и порогами в `search.*`.
- [x] Тесты: `QueryTextTest` (слова ≥3 букв, 2-буквенные — только как точный префикс),
      `HybridDocsSearchTest` (SQL содержит trgm-ветку и фильтр доступа; текстовые ветки не задают `found`;
      `txt_all` дедуплицирует `chunk_id`; без `pg_trgm`/без слов запрос не ломается).

## Не входит

- Смена модели эмбеддингов, пересчёт векторов, смена `tsvector`/`russian` и порогов сходства по вектору.
- Строгая нечёткость (`strict_word_similarity` / оператор `<<%`) не используется — обычный `word_similarity`.
- Изменение контракта `docs_search`; замер eval — отдельным шагом после выкладки.

## Ограничения

- БД: `postgres` пользователь шлюза — не суперпользователь, поэтому расширение ставится в миграции
  `V5__trgm.sql` (`CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public`) и в `01-databases.sh`
  (аналогично `vector`). На существующей БД миграция выполняется Flyway при старте rag.
- SQL: `:words text[]` передаётся как объединённый массив; при пустом списке — неёмкость условию.
  `trgm`-условие ограничено `:fuzzyPool` (по умолчанию 60), чтобы не раздувать отбор.
- Слова запроса: `normalize` (lower, ё→е, ≤200) не меняется; в `tsquery` добавляются 2-буквенные
  слова с `:*`; в `:words` — слова ≥3 букв.
- `SET LOCAL pg_trgm.word_similarity_threshold = fuzzyThreshold` выставляется перед запросом: оператор `w <% lower(c.text)`
  берёт порог из GUC и только так использует GIN-индекс `chunks_text_lower_trgm`; без нечётких слов GUC не трогаем.
- Интерфейсы API (`SearchResult`, `DocHit`, `Candidate`) не меняются.

## Пре-мортем

- `tsquery` с `:*` и `|` синтаксически безопасен: слова — `[\p{L}\p{N}]+`, скобок/спецсимволов нет.
- Опечатка без текстового совпадения остаётся «не нашлось» — это ожидаемо; метрика — eval.
- `word_similarity(word, text_lower)` с коротким словом (3 буквы) ложно срабатывает на частых словах:
  порог 0.45 и минимальная длина 3 отсекают большую часть; проверяется eval-прогоном.
- Закрытый документ не должен появляться через trgm: фильтр `d.access` повторён до `LIMIT :fuzzyPool`.
- Пустая выборка `:words` (запрос без слов ≥3 букв) не должна давать `unnest('{}')` + `%` = false;
  ветка отключается `:hasWords`.
- Без `pg_trgm` (откат миграции) запрос не вызывается: миграция идёт до старта сервиса.

## План

| # | Шаг | Файлы | Проверка |
|---|---|---|---|
| 1 ✅ | Миграция + расширение | `services/rag/rag-search/src/main/resources/db/rag/V5__trgm.sql`, `deploy/postgres/init/01-databases.sh` | Flyway на пустой БД; `01-databases.sh` на новом томе |
| 2 ✅ | Слова и tsquery | `services/rag/rag-search/src/main/kotlin/org/mytpu/rag/search/search/QueryText.kt` | `QueryTextTest` |
| 3 ✅ | Нечёткая ветка SQL и `found` | `HybridDocsSearch.kt`, `RagProperties.kt`, `application.yml` (если есть секция search) | `HybridDocsSearchTest`; `mvn -pl services/rag/rag-search -am test` (JDK 25) |
| 4 | Документация и ручная проверка | `docs/DECISIONS.md`, `specs/README.md`, этот файл | eval на корпусе 486 док. (отдельный шаг) |

## Ход работ

- 2026-12-23 — спецификация написана; код реализован по «ок» владельца: `V5__trgm.sql`, `01-databases.sh`, `QueryText` (`orTsQuery` с `:*` для 2-буквенных, `fuzzyWords`), `HybridDocsSearch` (fuzzy-ветка с порогом similarity, `strong_txt` для `found`), настройки `RagProperties.Search` (`fuzzyEnabled`/`fuzzyThreshold`/`fuzzyFoundThreshold`/`fuzzyPool`). Компиляция `QueryText`/`HybridDocsSearch` (kotlinc 2.3.21, JDK 25) и тесты `QueryTextTest` (4/4), `HybridDocsSearchTest` (3/3) пройдены вручную через JUnit Launcher; полный `mvn test` и eval на корпусе — на ПК с Maven/БД.
- 2026-12-23 (вечер) — по замеру eval (hit@3 0.76→0.70, ложные «нашлось» 0→8 из 46) текстовые ветки больше не влияют на `found`: `strong_txt` и `fuzzyFoundThreshold` убраны, `found` — только векторные пороги; `txt_all` дедуплицирует `chunk_id` через `GROUP BY` (один RRF-балл на кусок); fuzzy переведена на `word_similarity`/`<%` (PR #79). Переиндексация не нужна.
