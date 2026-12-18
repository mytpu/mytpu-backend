import { Component, computed, inject, OnInit, signal } from '@angular/core';
import { I18n } from '../../../core/i18n/i18n.service';
import { TPipe } from '../../../core/i18n/t.pipe';
import { BadgeComponent } from '../../../ui/badge/badge.component';
import { ButtonComponent } from '../../../ui/button/button.component';
import { DateRange, DateRangeComponent } from '../../../ui/date-range/date-range.component';
import { EmptyStateComponent } from '../../../ui/empty-state/empty-state.component';
import { IconComponent } from '../../../ui/icon/icon.component';
import { SelectComponent, SelectOption } from '../../../ui/select/select.component';
import { SkeletonComponent } from '../../../ui/skeleton/skeleton.component';
import { TableComponent } from '../../../ui/table/table.component';
import { AdminAuditApi } from './admin-audit.api';
import { AdminRow } from './admin-audit.model';
import { PERIOD_PRESETS, Period, rangeForPeriod } from './admin-audit.period';
import { AuditView, auditView } from './admin-audit.view';

const PAGE = 100;
const OBJECT_TYPES = ['mode', 'tool', 'integration', 'key', 'key_request', 'connector', 'rag'];

@Component({
  selector: 'app-admin-audit-page',
  standalone: true,
  imports: [
    TPipe,
    BadgeComponent,
    ButtonComponent,
    DateRangeComponent,
    EmptyStateComponent,
    IconComponent,
    SelectComponent,
    SkeletonComponent,
    TableComponent,
  ],
  templateUrl: './admin-audit.page.html',
  styleUrl: './admin-audit.page.css',
})
export class AdminAuditPage implements OnInit {
  private readonly api = inject(AdminAuditApi);
  private readonly i18n = inject(I18n);
  private readonly t = this.i18n.t.bind(this.i18n);

  readonly rows = signal<AuditView[]>([]);
  readonly hasRows = computed(() => this.rows().length > 0);
  readonly loading = signal<boolean>(true);
  readonly loadingMore = signal<boolean>(false);
  readonly hasMore = signal<boolean>(false);
  readonly error = signal<string | null>(null);
  readonly exporting = signal<boolean>(false);
  readonly exportError = signal<string | null>(null);
  readonly expanded = signal<ReadonlySet<number>>(new Set());

  readonly actorFilter = signal<string>('');
  readonly typeFilter = signal<string>('');
  readonly rangeFrom = signal<Date>(rangeForPeriod('today').from);
  readonly rangeTo = signal<Date>(rangeForPeriod('today').to);
  readonly activePeriod = signal<Period | null>('today');
  readonly rangeError = signal<string | null>(null);
  readonly periodPresets = PERIOD_PRESETS;
  private requestSeq = 0;

  private readonly knownActors = signal<ReadonlyMap<string, string>>(new Map());

  readonly typeOptions: SelectOption[] = [
    { value: '', label: this.t('mcp.adminAudit.filterActionAll') },
    ...OBJECT_TYPES.map((type) => ({ value: type, label: this.t(`mcp.adminAudit.objects.${type}`) })),
  ];
  readonly actorOptions = computed<SelectOption[]>(() => [
    { value: '', label: this.t('mcp.adminAudit.filterActorAll') },
    ...Array.from(this.knownActors(), ([id, owner]) => ({ value: id, label: owner || id, hint: owner ? id : undefined })),
  ]);

  readonly columns = [
    { title: this.t('mcp.adminAudit.colWhen'), width: '108px' },
    { title: this.t('mcp.adminAudit.colWho'), width: '170px' },
    { title: this.t('mcp.adminAudit.colAction'), width: '200px' },
    { title: this.t('mcp.adminAudit.colChange') },
    { title: '', width: '120px' },
  ];

  ngOnInit(): void {
    this.loadData();
  }

  loadData(): void {
    const seq = ++this.requestSeq;
    this.loading.set(true);
    this.loadingMore.set(false);
    this.error.set(null);
    this.expanded.set(new Set());
    this.fetch(undefined, (views) => this.rows.set(views), () => this.loading.set(false), () => seq === this.requestSeq);
  }

  loadMore(): void {
    const last = this.rows().at(-1);
    if (!last || this.loadingMore() || this.loading()) return;
    const seq = this.requestSeq;
    this.loadingMore.set(true);
    this.fetch(last.row.id, (views) => this.rows.update((rows) => [...rows, ...views]), () => this.loadingMore.set(false),
      () => seq === this.requestSeq);
  }

  private fetch(before: number | undefined, apply: (views: AuditView[]) => void, done: () => void,
                current: () => boolean): void {
    const from = this.rangeFrom();
    const to = this.rangeTo();
    if (from.getTime() > to.getTime()) {
      this.rangeError.set('mcp.adminAudit.rangeError');
      done();
      return;
    }
    this.rangeError.set(null);
    this.api
      .list({
        from: from.toISOString(),
        to: to.toISOString(),
        actor: this.actorFilter() || undefined,
        type: this.typeFilter() || undefined,
        before,
        limit: PAGE,
      })
      .subscribe({
        next: (res) => {
          if (!current()) return;
          this.recordActors(res);
          apply(res.map((row) => auditView(row, this.t)));
          this.hasMore.set(res.length === PAGE);
          done();
        },
        error: (err) => {
          if (!current()) return;
          this.error.set(err.message || 'Error');
          done();
        },
      });
  }

  private recordActors(rows: AdminRow[]): void {
    const known = this.knownActors();
    const fresh = rows.filter((r) => r.actorId && !known.has(r.actorId));
    if (fresh.length === 0) return;
    const next = new Map(known);
    for (const r of fresh) next.set(r.actorId, r.actorOwner);
    this.knownActors.set(next);
  }

  toggle(id: number): void {
    this.expanded.update((set) => {
      const next = new Set(set);
      if (!next.delete(id)) next.add(id);
      return next;
    });
  }

  onActorChange(val: string): void {
    this.actorFilter.set(val);
    this.loadData();
  }

  onTypeChange(val: string): void {
    this.typeFilter.set(val);
    this.loadData();
  }

  onPreset(period: Period): void {
    this.activePeriod.set(period);
    this.applyRange(rangeForPeriod(period));
  }

  onRangeChange(range: DateRange): void {
    this.activePeriod.set(null);
    this.applyRange(range);
  }

  private applyRange(range: DateRange): void {
    if (range.from.getTime() > range.to.getTime()) {
      this.rangeError.set('mcp.adminAudit.rangeError');
      return;
    }
    this.rangeFrom.set(range.from);
    this.rangeTo.set(range.to);
    this.rangeError.set(null);
    this.loadData();
  }

  resetFilters(): void {
    this.actorFilter.set('');
    this.typeFilter.set('');
    this.activePeriod.set('today');
    this.applyRange(rangeForPeriod('today'));
  }

  exportCsv(): void {
    const from = this.rangeFrom();
    const to = this.rangeTo();
    if (from.getTime() > to.getTime()) {
      this.rangeError.set('mcp.adminAudit.rangeError');
      return;
    }
    this.exporting.set(true);
    this.exportError.set(null);
    this.api
      .downloadCsv({
        from: from.toISOString(),
        to: to.toISOString(),
        actor: this.actorFilter() || undefined,
        type: this.typeFilter() || undefined,
      })
      .subscribe({
        next: (csv) => {
          this.exporting.set(false);
          this.downloadCsvFile(csv);
        },
        error: () => {
          this.exporting.set(false);
          this.exportError.set(this.i18n.t('mcp.adminAudit.exportError'));
        },
      });
  }

  private downloadCsvFile(csv: string): void {
    const content = csv.startsWith('\uFEFF') ? csv : '\uFEFF' + csv;
    const blob = new Blob([content], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `admin-audit-${new Date().toISOString().substring(0, 10)}.csv`;
    a.click();
    URL.revokeObjectURL(url);
  }
}
