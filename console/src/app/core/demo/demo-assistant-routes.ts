import { HttpRequest } from '@angular/common/http';
import { RouteResult } from './demo-routes';
import { INITIAL_ASSISTANT_QUESTIONS } from './demo-fixtures-assistant';
import {
  AssistantEvalReport, AssistantEvalRunDetail, AssistantEvalRunSummary,
} from '../../features/rag/eval/eval.model';

const PREFIX = '/admin/api/assistant';

export class DemoAssistantRoutes {
  private readonly questions = INITIAL_ASSISTANT_QUESTIONS.map((q) => ({
    ...q,
    args: { ...q.args },
    mustContain: [...q.mustContain],
  }));
  private readonly runs: AssistantEvalRunSummary[] = [];
  private readonly details = new Map<number, AssistantEvalRunDetail>();
  private nextRunId = 1;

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
    if (sub === '/eval/runs' && method === 'GET') {
      return { status: 200, body: this.runs };
    }
    if (sub === '/eval/runs' && method === 'POST') {
      return { status: 202, body: this.startRun() };
    }
    const runMatch = sub.match(/^\/eval\/runs\/(\d+)$/);
    if (runMatch && method === 'GET') {
      const detail = this.details.get(Number(runMatch[1]));
      return detail ? { status: 200, body: detail } : { status: 404, body: { error: 'eval_run_not_found' } };
    }
    return { status: 404, body: { error: 'not_found' } };
  }

  private startRun(): AssistantEvalRunSummary {
    const now = new Date().toISOString();
    const id = this.nextRunId++;
    const rows = this.questions.map((q, i) => {
      const failed = i % 9 === 0;
      return {
        question: { ...q },
        answer: failed ? null : 'Демо-ответ ассистента',
        outcome: failed ? 'error' : (q.tool ? 'llm' : 'direct'),
        calls: q.tool ? [{ tool: q.tool, arguments: { ...q.args } }] : [],
        toolCorrect: !failed,
        argsChecked: !!q.tool,
        argsCorrect: !failed,
        answerChecked: q.mustContain.length > 0,
        answerCorrect: !failed,
        direct: !q.tool,
        promptTokens: 120,
        completionTokens: 24,
        durationMillis: 600 + i * 7,
        error: failed ? 'upstream_timeout' : null,
      };
    });
    const errors = rows.filter((row) => row.error).length;
    const summary: AssistantEvalRunSummary = {
      id, at: now, finishedAt: now, status: 'done', total: rows.length, errors,
      toolRate: 0.91, argsRate: 0.89, answerRate: 0.93, directRate: 0.44,
      averageMillis: 912, p95Millis: 2400,
      toolThresholdMet: true, answerThresholdMet: true, directThresholdMet: true,
      promptTokens: 12000, completionTokens: 2400, costConfigured: false, estimatedCost: 0,
    };
    const report: AssistantEvalReport = { rows, total: rows.length, errors };
    this.runs.unshift(summary);
    this.details.set(id, { summary, errorCode: null, report });
    return summary;
  }
}
