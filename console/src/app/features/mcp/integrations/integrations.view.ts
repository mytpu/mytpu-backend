import { IntegrationView, ToolView } from './integrations.model';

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
