import { Component, computed, input } from '@angular/core';
import { TPipe } from '../../../core/i18n/t.pipe';
import { BadgeComponent, BadgeKind } from '../../../ui/badge/badge.component';
import { CardComponent } from '../../../ui/card/card.component';
import { AssistantEvalRow, AssistantEvalRunDetail, AssistantEvalRunSummary } from './eval.model';

/** Итог последнего замера ассистента: метрики, пороги и список промахов. */
@Component({
  selector: 'app-eval-assistant-run',
  standalone: true,
  imports: [TPipe, BadgeComponent, CardComponent],
  templateUrl: './eval-assistant-run.component.html',
  styleUrl: './eval-assistant-run.component.css',
})
export class EvalAssistantRunComponent {
  readonly run = input.required<AssistantEvalRunSummary | null>();
  readonly detail = input<AssistantEvalRunDetail | null>(null);

  readonly misses = computed<AssistantEvalRow[]>(() => {
    const rows = this.detail()?.report?.rows ?? [];
    return rows.filter((row) => row.error || !row.toolCorrect
      || (row.argsChecked && !row.argsCorrect)
      || (row.answerChecked && !row.answerCorrect));
  });

  statusKind(status: string): BadgeKind {
    if (status === 'done') return 'ok';
    if (status === 'failed') return 'danger';
    return 'info';
  }

  percent(value: number | null | undefined): string {
    if (value === null || value === undefined) return '—';
    return `${(value * 100).toFixed(1).replace('.', ',')}%`;
  }

  formatDateTime(iso: string | null | undefined): string {
    if (!iso) return '—';
    return new Date(iso).toLocaleString('ru-RU', {
      day: '2-digit', month: '2-digit', year: 'numeric', hour: '2-digit', minute: '2-digit',
    });
  }

  formatArgs(args: Record<string, string> | null | undefined): string {
    const entries = Object.entries(args ?? {});
    return entries.length ? entries.map(([key, value]) => `${key}: ${value}`).join(', ') : '—';
  }

  formatCalls(calls: AssistantEvalRow['calls']): string {
    return calls.length ? calls.map((call) => call.tool).join(', ') : '—';
  }
}
