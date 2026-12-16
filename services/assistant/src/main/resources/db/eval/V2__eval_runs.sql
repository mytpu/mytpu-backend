-- Прогоны замера ассистента из консоли (POST /admin/eval/runs): сводка для списка и полный отчёт в jsonb.
CREATE TABLE IF NOT EXISTS assistant_eval_runs (
    id bigserial PRIMARY KEY,
    started_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    status text NOT NULL DEFAULT 'running',
    total int NOT NULL,
    errors int,
    tool_rate double precision,
    args_rate double precision,
    answer_rate double precision,
    direct_rate double precision,
    average_millis double precision,
    p95_millis bigint,
    tool_threshold_met boolean,
    answer_threshold_met boolean,
    direct_threshold_met boolean,
    prompt_tokens bigint,
    completion_tokens bigint,
    cost_configured boolean,
    estimated_cost double precision,
    report jsonb,
    error_code text
);

CREATE INDEX IF NOT EXISTS assistant_eval_runs_started_idx ON assistant_eval_runs (id DESC);
