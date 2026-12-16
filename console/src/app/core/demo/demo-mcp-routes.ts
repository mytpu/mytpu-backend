import { HttpRequest } from '@angular/common/http';
import { RouteResult } from './demo-routes';
import { DemoMcpStore } from './demo-mcp-store';

export class DemoMcpRoutes {
  constructor(private readonly store: DemoMcpStore) {}

  handle(req: HttpRequest<unknown>, path: string, method: string, getParam: (k: string) => string | null): RouteResult | null {
    if (path === '/admin/api/catalog' && method === 'GET') {
      return { status: 200, body: this.store.getCatalog() };
    }

    const matchIntegState = path.match(/^\/admin\/api\/integrations\/([^/]+)\/state$/);
    if (matchIntegState && method === 'PUT') {
      const b = req.body as any;
      return { status: 200, body: this.store.updateIntegrationState(matchIntegState[1], b?.enabled, b?.reason) };
    }

    const matchToolState = path.match(/^\/admin\/api\/tools\/([^/]+)\/state$/);
    if (matchToolState && method === 'PUT') {
      const b = req.body as any;
      return { status: 200, body: this.store.updateToolState(matchToolState[1], b?.enabled, b?.reason) };
    }

    const matchToolLimits = path.match(/^\/admin\/api\/tools\/([^/]+)\/limits$/);
    if (matchToolLimits && method === 'PUT') {
      return { status: 200, body: this.store.updateToolLimits(matchToolLimits[1], req.body as any) };
    }

    if (path === '/admin/api/mode') {
      if (method === 'GET') return { status: 200, body: this.store.getMode() };
      if (method === 'PUT') return { status: 200, body: this.store.changeMode(req.body as any) };
    }

    if (path === '/admin/api/audit' && method === 'GET') {
      const from = getParam('from') || undefined;
      const to = getParam('to') || undefined;
      const client = getParam('client') || undefined;
      const tool = getParam('tool') || undefined;
      const outcome = getParam('outcome') || undefined;
      const limit = Number(getParam('limit')) || 50;
      const before = getParam('before') ? Number(getParam('before')) : undefined;
      return { status: 200, body: this.store.getCalls({ from, to, client, tool, outcome, limit, before }) };
    }

    if (path === '/admin/api/audit.csv' && method === 'GET') {
      const calls = this.store.getCalls({
        from: getParam('from') || undefined,
        to: getParam('to') || undefined,
        client: getParam('client') || undefined,
        tool: getParam('tool') || undefined,
        outcome: getParam('outcome') || undefined,
        limit: 1000,
      });
      const header = 'id;at;request_id;client_id;channel;tool;args_hash;outcome;error_code;cache_hit;duration_ms\n';
      const lines = calls.map((c) =>
        `${c.id};${c.at};${csvCell(c.requestId)};${csvCell(c.clientId)};${csvCell(c.channel)};${csvCell(c.tool)};${csvCell(c.argsHash)};${csvCell(c.outcome)};${csvCell(c.errorCode)};${c.cacheHit};${c.durationMs}`
      ).join('\n');
      return { status: 200, body: '\uFEFF' + header + lines };
    }

    if (path === '/admin/api/admin-audit' && method === 'GET') {
      const from = getParam('from') || undefined;
      const to = getParam('to') || undefined;
      const actor = getParam('actor') || undefined;
      const type = getParam('type') || undefined;
      const object = getParam('object') || undefined;
      const limit = Number(getParam('limit')) || 50;
      const before = getParam('before') ? Number(getParam('before')) : undefined;
      return { status: 200, body: this.store.getAdminAudit({ from, to, actor, type, object, limit, before }) };
    }

    if (path === '/admin/api/admin-audit.csv' && method === 'GET') {
      const rows = this.store.getAdminAudit({
        from: getParam('from') || undefined,
        to: getParam('to') || undefined,
        actor: getParam('actor') || undefined,
        type: getParam('type') || undefined,
        object: getParam('object') || undefined,
        limit: 100_000,
      });
      const header = 'id;at;actor_id;actor_owner;action;object_type;object_id;before;after\n';
      const lines = rows.map((r) => [
        r.id, r.at, csvCell(r.actorId), csvCell(r.actorOwner), csvCell(r.action),
        csvCell(r.objectType), csvCell(r.objectId), csvCell(r.before), csvCell(r.after),
      ].join(';')).join('\n');
      return { status: 200, body: '\uFEFF' + header + lines };
    }

    return null;
  }
}

function csvCell(value: string | null | undefined): string {
  if (value === null || value === undefined) return '';
  let text = String(value);
  if (/^[=+\-@\t\r]/.test(text)) text = `'${text}`;
  return `"${text.replace(/"/g, '""').replace(/[\n\r]/g, ' ')}"`;
}
