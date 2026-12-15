-- Вопросы замера ассистента «Мой ТПУ» (specs/console-review-fixes, шаг 8).
-- IF NOT EXISTS: на стенде таблица могла быть создана скриптом assistant_eval_questions.sql.
CREATE TABLE IF NOT EXISTS assistant_eval_questions (
    id text PRIMARY KEY,
    question text NOT NULL,
    intent text,
    tool text,
    args jsonb,
    must_contain jsonb NOT NULL DEFAULT '[]'::jsonb,
    source text,
    direct_ok boolean NOT NULL DEFAULT false,
    trap text,
    imported_at timestamptz NOT NULL DEFAULT now()
);
