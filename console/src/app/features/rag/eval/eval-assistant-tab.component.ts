import { Component, computed, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { forkJoin } from 'rxjs';
import { TPipe } from '../../../core/i18n/t.pipe';
import { I18n } from '../../../core/i18n/i18n.service';
import { SessionStore } from '../../../core/session/session.store';
import { BadgeComponent } from '../../../ui/badge/badge.component';
import { ButtonComponent } from '../../../ui/button/button.component';
import { CardComponent } from '../../../ui/card/card.component';
import { EmptyStateComponent } from '../../../ui/empty-state/empty-state.component';
import { SkeletonComponent } from '../../../ui/skeleton/skeleton.component';
import { EvalApi } from './eval.api';
import { AssistantEvalQuestion, AssistantEvalRunDetail, AssistantEvalRunSummary } from './eval.model';
import { EvalAssistantRunComponent } from './eval-assistant-run.component';

@Component({
  selector: 'app-eval-assistant-tab',
  standalone: true,
  imports: [TPipe, BadgeComponent, ButtonComponent, CardComponent, EmptyStateComponent, SkeletonComponent, EvalAssistantRunComponent],
  templateUrl: './eval-assistant-tab.component.html',
  styleUrl: './eval-assistant-tab.component.css',
})
export class EvalAssistantTabComponent implements OnInit {
  private readonly api = inject(EvalApi);
  private readonly i18n = inject(I18n);
  private readonly destroyRef = inject(DestroyRef);
  readonly sessionStore = inject(SessionStore);

  readonly questions = signal<AssistantEvalQuestion[]>([]);
  readonly total = signal<number>(0);
  readonly loading = signal<boolean>(true);
  readonly importing = signal<boolean>(false);
  readonly starting = signal<boolean>(false);
  readonly error = signal<string | null>(null);
  readonly notice = signal<string | null>(null);
  readonly runs = signal<AssistantEvalRunSummary[]>([]);
  readonly latestRunDetail = signal<AssistantEvalRunDetail | null>(null);
  readonly latestRun = computed(() => this.runs()[0] ?? null);
  readonly running = computed(() => this.starting() || this.latestRun()?.status === 'running');
  private pollTimer: ReturnType<typeof setInterval> | null = null;

  ngOnInit(): void {
    this.load(true);
    this.destroyRef.onDestroy(() => this.stopPolling());
  }

  load(showLoading = false): void {
    if (showLoading) this.loading.set(true);
    forkJoin({
      questions: this.api.getAssistantQuestions(),
      runs: this.api.getAssistantRuns(),
    })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          this.questions.set(res.questions.questions);
          this.total.set(res.questions.total);
          this.loading.set(false);
          this.error.set(null);
          this.applyRuns(res.runs);
        },
        error: () => {
          this.loading.set(false);
          this.error.set(this.i18n.t('rag.eval.assistant.errorLoad'));
        },
      });
  }

  reload(): void {
    this.load(true);
  }

  runEval(): void {
    if (!this.sessionStore.canChange() || this.running() || this.questions().length === 0) return;
    this.starting.set(true);
    this.notice.set(null);
    this.error.set(null);
    this.api
      .startAssistantRun()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (run) => {
          this.starting.set(false);
          this.latestRunDetail.set(null);
          this.applyRuns([run, ...this.runs().filter((r) => r.id !== run.id)]);
        },
        error: () => {
          this.starting.set(false);
          this.error.set(this.i18n.t('rag.eval.assistant.errorRun'));
        },
      });
  }

  importQuestions(): void {
    if (!this.sessionStore.canChange() || this.importing()) return;
    this.importing.set(true);
    this.notice.set(null);
    this.error.set(null);
    this.api
      .importAssistantQuestions()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          this.importing.set(false);
          this.notice.set(this.i18n.t('rag.eval.assistant.imported', { added: res.added, total: res.total }));
          this.load(false);
        },
        error: () => {
          this.importing.set(false);
          this.error.set(this.i18n.t('rag.eval.assistant.errorImport'));
        },
      });
  }

  formatArgs(args: Record<string, string> | null | undefined): string {
    const entries = Object.entries(args ?? {});
    return entries.length ? entries.map(([key, value]) => `${key}: ${value}`).join(', ') : '—';
  }

  formatFacts(facts: string[] | null | undefined): string {
    return facts && facts.length ? facts.join(' · ') : '—';
  }

  sourceHost(url: string): string {
    try {
      return new URL(url).host;
    } catch {
      return url;
    }
  }

  private applyRuns(list: AssistantEvalRunSummary[]): void {
    this.runs.set(list);
    const latest = list[0];
    if (latest?.status === 'running') {
      this.startPolling();
      return;
    }
    this.stopPolling();
    if (latest?.status === 'done' && this.latestRunDetail()?.summary.id !== latest.id) {
      this.loadRunDetail(latest.id);
    }
  }

  private startPolling(): void {
    if (this.pollTimer !== null) return;
    this.pollTimer = setInterval(() => this.refreshRuns(), 2000);
  }

  private stopPolling(): void {
    if (this.pollTimer !== null) {
      clearInterval(this.pollTimer);
      this.pollTimer = null;
    }
  }

  private refreshRuns(): void {
    this.api
      .getAssistantRuns()
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (list) => this.applyRuns(list),
        error: () => {
          this.stopPolling();
          this.error.set(this.i18n.t('rag.eval.assistant.errorRun'));
        },
      });
  }

  private loadRunDetail(id: number): void {
    this.api
      .getAssistantRun(id)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (detail) => this.latestRunDetail.set(detail),
        error: () => this.error.set(this.i18n.t('rag.eval.assistant.errorResult')),
      });
  }
}
