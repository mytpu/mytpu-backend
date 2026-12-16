import {
  Component,
  DestroyRef,
  inject,
  OnInit,
  signal,
} from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { Router } from '@angular/router';
import { TPipe } from '../../../core/i18n/t.pipe';
import { I18n } from '../../../core/i18n/i18n.service';
import { SessionStore } from '../../../core/session/session.store';
import { BadgeComponent } from '../../../ui/badge/badge.component';
import { ButtonComponent } from '../../../ui/button/button.component';
import { CardComponent } from '../../../ui/card/card.component';
import { EmptyStateComponent } from '../../../ui/empty-state/empty-state.component';
import { IconComponent } from '../../../ui/icon/icon.component';
import { SkeletonComponent } from '../../../ui/skeleton/skeleton.component';
import { ToggleComponent } from '../../../ui/toggle/toggle.component';
import { DocumentDeleteDialogComponent } from './document-delete-dialog.component';
import { DocumentsApi } from './documents.api';
import { DocumentRow } from './documents.model';
import { DocumentsListState } from './documents.state';

const PAGE = 50;

@Component({
  selector: 'app-documents-page',
  standalone: true,
  imports: [
    FormsModule,
    TPipe,
    BadgeComponent,
    ButtonComponent,
    CardComponent,
    EmptyStateComponent,
    IconComponent,
    SkeletonComponent,
    ToggleComponent,
    DocumentDeleteDialogComponent,
  ],
  templateUrl: './documents.page.html',
  styleUrl: './documents.page.css',
})
export class DocumentsPage implements OnInit {
  private readonly api = inject(DocumentsApi);
  private readonly i18n = inject(I18n);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);
  private readonly listState = inject(DocumentsListState);
  readonly sessionStore = inject(SessionStore);

  readonly items = signal<DocumentRow[]>([]);
  readonly loading = signal<boolean>(true);
  readonly error = signal<string | null>(null);
  readonly page = signal<number>(1);
  readonly hasMore = signal<boolean>(false);

  readonly searchQuery = signal<string>('');
  readonly statusFilter = signal<string>('active');
  readonly docToDelete = signal<DocumentRow | null>(null);
  private cursors: (number | undefined)[] = [undefined];

  ngOnInit(): void {
    const saved = this.listState.snapshot;
    if (saved) {
      this.searchQuery.set(saved.searchQuery);
      this.statusFilter.set(saved.statusFilter);
      this.page.set(saved.page);
      this.cursors = saved.cursors.length ? [...saved.cursors] : [undefined];
      this.items.set(saved.items);
      this.hasMore.set(saved.hasMore);
    }
    this.load(true);
  }

  load(showLoading = false): void {
    if (showLoading) this.loading.set(true);
    this.api
      .list({
        q: this.searchQuery(),
        status: this.statusFilter(),
        before: this.cursors[this.page() - 1],
        limit: PAGE + 1,
      })
      .pipe(takeUntilDestroyed(this.destroyRef))
      .subscribe({
        next: (rows) => {
          this.hasMore.set(rows.length > PAGE);
          this.items.set(rows.slice(0, PAGE));
          this.loading.set(false);
          this.error.set(null);
        },
        error: () => {
          this.error.set(this.i18n.t('rag.documents.errorLoad'));
          this.loading.set(false);
        },
      });
  }

  reload(): void {
    this.load(true);
  }

  nextPage(): void {
    const last = this.items().at(-1);
    if (!last || !this.hasMore() || this.loading()) return;
    this.cursors[this.page()] = last.id;
    this.page.update((n) => n + 1);
    this.items.set([]);
    this.load(true);
  }

  prevPage(): void {
    if (this.page() <= 1 || this.loading()) return;
    this.page.update((n) => n - 1);
    this.items.set([]);
    this.load(true);
  }

  private resetPaging(): void {
    this.page.set(1);
    this.cursors = [undefined];
    this.hasMore.set(false);
  }

  onSearchChange(q: string): void {
    this.searchQuery.set(q);
    this.resetPaging();
    this.load(false);
  }

  setStatusFilter(status: string): void {
    this.statusFilter.set(status);
    this.resetPaging();
    this.load(false);
  }

  resetFilters(): void {
    this.searchQuery.set('');
    this.statusFilter.set('all');
    this.resetPaging();
    this.load(true);
  }

  openDoc(id: number): void {
    this.listState.save({
      searchQuery: this.searchQuery(),
      statusFilter: this.statusFilter(),
      page: this.page(),
      cursors: [...this.cursors],
      items: [...this.items()],
      hasMore: this.hasMore(),
    });
    this.router.navigate(['/rag/documents', id], { state: { fromDocuments: true } });
  }

  toggleStatus(doc: DocumentRow): void {
    const nextStatus = doc.status === 'active' ? 'disabled' : 'active';
    this.api.updateStatus(doc.id, nextStatus).subscribe({
      next: (updated) => {
        this.items.update((list) =>
          list.map((x) => (x.id === doc.id ? { ...x, status: updated.status } : x)),
        );
      },
      error: () => this.error.set(this.i18n.t('rag.documents.errorToggleStatus')),
    });
  }

  promptDelete(doc: DocumentRow): void {
    this.docToDelete.set(doc);
  }

  confirmDelete(): void {
    const doc = this.docToDelete();
    if (!doc) return;
    this.api.delete(doc.id).subscribe({
      next: () => {
        this.docToDelete.set(null);
        this.items.update((list) => list.filter((x) => x.id !== doc.id));
        if (this.items().length === 0 && this.page() > 1) this.prevPage();
      },
      error: () => this.error.set(this.i18n.t('rag.documents.errorDelete')),
    });
  }

  sourceName(doc: DocumentRow): string {
    const host = this.hostOf(doc.url);
    if (host) return host;
    switch (doc.sourceId) {
      case 1: return 'tpu.ru';
      case 2: return this.i18n.t('rag.documents.sourceBaseTpu');
      default: return this.i18n.t('rag.documents.sourceConsole');
    }
  }

  private hostOf(url: string): string | null {
    try {
      const parsed = new URL(url);
      if (parsed.protocol === 'http:' || parsed.protocol === 'https:') return parsed.hostname;
    } catch {
      // Загруженный файл без URL: подпись источника остаётся прежней.
    }
    return null;
  }

  formatShortDate(iso?: string): string {
    if (!iso) return '—';
    return new Date(iso).toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit' });
  }
}
