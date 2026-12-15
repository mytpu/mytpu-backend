import {
  Component,
  DestroyRef,
  inject,
  OnInit,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { catchError, forkJoin, interval, of } from 'rxjs';
import { AdminError } from '../../../core/api/api';
import { TPipe } from '../../../core/i18n/t.pipe';
import { I18n } from '../../../core/i18n/i18n.service';
import { SessionStore } from '../../../core/session/session.store';
import { BadgeComponent } from '../../../ui/badge/badge.component';
import { ButtonComponent } from '../../../ui/button/button.component';
import { CardComponent } from '../../../ui/card/card.component';
import { EmptyStateComponent } from '../../../ui/empty-state/empty-state.component';
import { SkeletonComponent } from '../../../ui/skeleton/skeleton.component';
import { SourceDeleteDialogComponent } from './source-delete-dialog.component';
import { SourceDropzoneComponent } from './source-dropzone.component';
import { SourcesApi } from './sources.api';
import { JobItem, SourceItem } from './sources.model';
import * as sourcesView from './sources.view';

@Component({
  selector: 'app-sources-page',
  standalone: true,
  imports: [
    TPipe,
    BadgeComponent,
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    SkeletonComponent,
    SourceDropzoneComponent,
    SourceDeleteDialogComponent,
  ],
  templateUrl: './sources.page.html',
  styleUrl: './sources.page.css',
})
export class SourcesPage implements OnInit {
  private readonly api = inject(SourcesApi);
  private readonly i18n = inject(I18n);
  private readonly destroyRef = inject(DestroyRef);
  readonly sessionStore = inject(SessionStore);

  readonly sources = signal<SourceItem[]>([]);
  readonly jobs = signal<JobItem[]>([]);
  readonly loading = signal<boolean>(true);
  readonly error = signal<string | null>(null);
  readonly actionError = signal<string | null>(null);
  readonly actionNotice = signal<string | null>(null);
  readonly reindexing = signal<boolean>(false);
  readonly sourceToDelete = signal<SourceItem | null>(null);

  ngOnInit(): void {
    this.load(true);
    interval(2000)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe(() => {
        const hasActiveJobs = this.jobs().some((j) => j.status === 'running' || j.status === 'queued');
        if (hasActiveJobs) {
          this.pollJobs();
        }
      });
  }

  load(showLoading = false): void {
    if (showLoading) {
      this.loading.set(true);
      this.actionError.set(null);
      this.actionNotice.set(null);
    }
    forkJoin({
      sources: this.api.list(),
      jobs: this.api.getJobs(10),
    })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (res) => {
          this.sources.set(res.sources);
          this.jobs.set(res.jobs);
          this.loading.set(false);
          this.error.set(null);
        },
        error: () => {
          this.error.set(this.i18n.t('rag.sources.errorLoad'));
          this.loading.set(false);
        },
      });
  }

  private pollJobs(): void {
    this.api
      .getJobs(10)
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (jobs) => {
          this.jobs.set(jobs);
          this.api.list().subscribe((srcs) => this.sources.set(srcs));
        },
      });
  }

  reload(): void {
    this.load(true);
  }

  onSourceCreated(res: { sourceId: number; jobId: number }): void {
    this.load(false);
  }

  reindexAll(): void {
    if (this.reindexing()) return;
    const all = this.sources();
    const withFile = all.filter((s) => this.hasFile(s));
    const skipped = all.filter((s) => !this.hasFile(s));
    this.actionError.set(null);
    this.actionNotice.set(skipped.length
      ? this.i18n.t('rag.sources.skipNoFile', { names: skipped.map((s) => s.title).join(', ') })
      : null);
    if (withFile.length === 0) return;
    this.reindexing.set(true);
    forkJoin(withFile.map((s) => this.api.reindex(s.id).pipe(catchError(() => of(null))))).subscribe((results) => {
      const failed = results.filter((r) => r === null).length;
      this.reindexing.set(false);
      if (failed > 0) this.actionError.set(this.i18n.t('rag.sources.errorReindexPartial', { count: failed }));
      this.pollJobs();
    });
  }

  reindexSource(s: SourceItem): void {
    if (this.reindexing() || !this.hasFile(s)) return;
    this.actionError.set(null);
    this.actionNotice.set(null);
    this.reindexing.set(true);
    this.api.reindex(s.id).subscribe({
      next: () => {
        this.reindexing.set(false);
        this.pollJobs();
      },
      error: (err) => {
        this.reindexing.set(false);
        this.actionError.set(err instanceof AdminError && err.code === 'source_no_file'
          ? this.i18n.t('rag.sources.skipNoFileOne', { name: s.title })
          : this.i18n.t('rag.sources.errorReindex'));
      },
    });
  }

  hasFile(s: SourceItem): boolean {
    return s.fileSize !== null;
  }

  promptDelete(s: SourceItem): void {
    this.sourceToDelete.set(s);
  }

  confirmDelete(): void {
    const s = this.sourceToDelete();
    if (!s) return;
    this.api.delete(s.id).subscribe({
      next: () => {
        this.sourceToDelete.set(null);
        this.load(false);
      },
      error: () => this.error.set(this.i18n.t('rag.sources.errorDelete')),
    });
  }

  tagLabel(kind: string): string {
    return sourcesView.tagLabel(kind, this.i18n.t.bind(this.i18n));
  }

  formatShortDate(iso?: string): string {
    return sourcesView.formatShortDate(iso);
  }

  jobBadgeKind(status: string) {
    return sourcesView.jobBadgeKind(status);
  }

  jobStatusLabel(status: string): string {
    return sourcesView.jobStatusLabel(status, this.i18n.t.bind(this.i18n));
  }

  stageActive(status: string, idx: number): boolean {
    return sourcesView.stageActive(status, idx);
  }
}
