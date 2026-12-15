import { HttpRequest } from '@angular/common/http';
import { RouteResult } from './demo-routes';
import { INITIAL_ASSISTANT_QUESTIONS } from './demo-fixtures-assistant';

const PREFIX = '/admin/api/assistant';

export class DemoAssistantRoutes {
  private readonly questions = INITIAL_ASSISTANT_QUESTIONS.map((q) => ({
    ...q,
    args: { ...q.args },
    mustContain: [...q.mustContain],
  }));

  handle(req: HttpRequest<unknown>, path: string, method: string): RouteResult | null {
    if (!path.startsWith(PREFIX)) return null;
    const sub = path.substring(PREFIX.length);
    if (method === 'POST' && (req.headers.get('Authorization') || '').startsWith('Bearer demo-viewer')) {
      return { status: 403, body: { error: 'insufficient_scope', message: 'Недостаточно прав для импорта' } };
    }
    if (sub === '/eval/questions' && method === 'GET') {
      return { status: 200, body: { questions: this.questions, total: this.questions.length } };
    }
    if (sub === '/eval/questions/import' && method === 'POST') {
      return { status: 200, body: { added: 0, total: this.questions.length } };
    }
    return { status: 404, body: { error: 'not_found' } };
  }
}
