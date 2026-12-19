import { FieldView, IntegrationStatus, IntegrationView, ToolView } from './integrations.model';

/** Интеграции одного API (api.tpu.ru) показываем в каталоге одним раскрываемым блоком. */
const TPU_API_IDS = new Set(['academic', 'auth', 'rasp']);

export interface IntegrationGroup {
  key: string;
  integration: IntegrationStatus;
  items: IntegrationView[];
  tools: { tool: ToolView; integration: IntegrationStatus }[];
  outputFields: FieldView[];
}

export function groupIntegrations(items: IntegrationView[]): IntegrationGroup[] {
  const groups: IntegrationGroup[] = [];
  for (const item of items) {
    const id = item.integration.id;
    if (!TPU_API_IDS.has(id)) {
      groups.push({
        key: id,
        integration: item.integration,
        items: [item],
        tools: item.tools.map((tool) => ({ tool, integration: item.integration })),
        outputFields: [...(item.outputFields ?? [])],
      });
      continue;
    }
    let group = groups.find((candidate) => candidate.key === 'api.tpu.ru');
    if (!group) {
      group = { key: 'api.tpu.ru', integration: item.integration, items: [], tools: [], outputFields: [] };
      groups.push(group);
    }
    group.items.push(item);
    group.tools.push(...item.tools.map((tool) => ({ tool, integration: item.integration })));
    group.outputFields = uniqueFields([...group.outputFields, ...(item.outputFields ?? [])]);
  }
  for (const group of groups) {
    if (group.key === 'api.tpu.ru') group.integration = aggregateIntegration(group.items);
  }
  return groups;
}

/** Группа как одна запись каталога: выбранная строка и карточка справа показывают все её инструменты. */
export function integrationGroupView(group: IntegrationGroup): IntegrationView {
  return {
    integration: group.integration,
    tools: group.tools.map((entry) => entry.tool),
    outputFields: group.outputFields,
  };
}

function aggregateIntegration(items: IntegrationView[]): IntegrationStatus {
  const head = items.find((item) => item.integration.id === 'auth') ?? items[0]!;
  const statuses = items.map((item) => item.integration);
  return {
    ...head.integration,
    health: worstHealth(statuses),
    scopes: uniqueBy(statuses.flatMap((status) => status.scopes), (scope) => scope.name),
    enabled: statuses.every((status) => status.enabled),
    missingSecrets: uniqueBy(statuses.flatMap((status) => status.missingSecrets), (secret) => secret),
    tools: uniqueBy(statuses.flatMap((status) => status.tools), (tool) => tool),
  };
}

const HEALTH_RANK: Record<string, number> = { UP: 0, NOT_CONFIGURED: 1, DEGRADED: 2, DOWN: 3 };

function worstHealth(statuses: IntegrationStatus[]): IntegrationStatus['health'] {
  return statuses.reduce(
    (worst, item) =>
      (HEALTH_RANK[item.health.status] ?? 0) > (HEALTH_RANK[worst.status] ?? 0) ? item.health : worst,
    statuses[0]?.health ?? { status: 'UP' },
  );
}

function uniqueFields(fields: FieldView[]): FieldView[] {
  return uniqueBy(fields, (field) => `${field.name}|${field.sensitivity}`);
}

function uniqueBy<T>(values: T[], keyOf: (value: T) => string): T[] {
  const seen = new Set<string>();
  return values.filter((value) => {
    const key = keyOf(value);
    if (seen.has(key)) return false;
    seen.add(key);
    return true;
  });
}

/** Выбранный инструмент по умолчанию: rasp.week, иначе первый доступный инструмент. */
export function defaultSelection(
  list: IntegrationView[],
): { tool: ToolView; integration: IntegrationView['integration'] } | null {
  for (const item of list) {
    const raspWeek = item.tools.find((t) => t.name === 'rasp.week');
    if (raspWeek) return { tool: raspWeek, integration: item.integration };
  }
  if (list.length && list[0].tools.length) {
    return { tool: list[0].tools[0], integration: list[0].integration };
  }
  return null;
}

export function filterIntegrations(items: IntegrationView[], query: string): IntegrationView[] {
  const q = query.trim().toLowerCase();
  if (!q) return items;
  return items
    .map((item) => ({
      ...item,
      tools: item.tools.filter(
        (t) => t.name.toLowerCase().includes(q) || t.description.toLowerCase().includes(q),
      ),
    }))
    .filter((item) => item.tools.length > 0 || item.integration.title.toLowerCase().includes(q));
}

export function replaceIntegration(list: IntegrationView[], updated: IntegrationView): IntegrationView[] {
  return list.map((i) => (i.integration.id === updated.integration.id ? updated : i));
}

export function replaceTool(list: IntegrationView[], updated: ToolView): IntegrationView[] {
  return list.map((i) => ({
    ...i,
    tools: i.tools.map((t) => (t.name === updated.name ? updated : t)),
  }));
}

export function setBusy(current: ReadonlySet<string>, id: string, busy: boolean): ReadonlySet<string> {
  const next = new Set(current);
  if (busy) next.add(id);
  else next.delete(id);
  return next;
}
