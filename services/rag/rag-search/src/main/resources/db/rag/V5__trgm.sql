-- pg_trgm: нечёткий полнотекст (опечатки и незавершённые слова) рядом с tsvector('russian').
-- Расширение ставит суперпользователь при создании БД (deploy/postgres/init); здесь — проверка/страховка.
-- Операторы триграмм лежат в схеме public: в SQL поиска similarity() и оператор % resolve через search_path.
CREATE EXTENSION IF NOT EXISTS pg_trgm WITH SCHEMA public;

-- Индекс по lower(text): поиск сравнивает слово запроса с нормализованным (lower, ё → е) текстом куска.
CREATE INDEX chunks_text_lower_trgm ON chunks USING gin (lower(text) public.gin_trgm_ops);
