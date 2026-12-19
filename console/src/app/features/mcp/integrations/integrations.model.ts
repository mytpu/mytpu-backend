export interface ToolLimitsOverride {
  cacheTtlMs?: number;
  timeoutMs?: number;
  ratePerMinute?: number;
}

export interface FieldView {
  name: string;
  sensitivity: string;
}

export interface ToolView {
  name: string;
  scope: string;
  kind: string;
  sensitivity: string;
  description: string;
  enabled: boolean;
  cacheTtlSeconds: number;
  timeoutMs: number;
  ratePerMinute: number;
  override: ToolLimitsOverride | null;
  /** Поля ответа, которые можно выключить у ключа. */
  fields?: FieldView[];
  /** Все поля ответа, включая публичные — только для показа в каталоге. */
  outputFields?: FieldView[];
}

export interface ScopeInfo {
  name: string;
  title: string;
  description?: string;
}

export interface IntegrationStatus {
  id: string;
  title: string;
  scopes: ScopeInfo[];
  enabled: boolean;
  health: { status: string; message?: string };
  missingSecrets: string[];
  tools: string[];
}

export interface IntegrationView {
  integration: IntegrationStatus;
  tools: ToolView[];
  /** Поля интеграции, не привязанные к отдельному инструменту (например, ресурсы учебных данных). */
  outputFields?: FieldView[];
}

export interface StateChange {
  enabled: boolean;
  reason?: string;
}

export interface LimitsChange {
  cacheTtlSeconds: number | null;
  timeoutMs: number | null;
  ratePerMinute: number | null;
}
