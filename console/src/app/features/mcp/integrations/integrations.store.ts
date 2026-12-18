import { computed, inject, Injectable, signal } from '@angular/core';
import { SessionStore } from '../../../core/session/session.store';
import { IntegrationsApi } from './integrations.api';
import { IntegrationStatus, IntegrationView, LimitsChange, ToolView } from './integrations.model';
import {
  defaultSelection,
  filterIntegrations,
  groupIntegrations,
  integrationGroupView,
  replaceIntegration,
  replaceTool,
  setBusy,
} from './integrations.view';

export interface PendingDisable {
  type: 'integration' | 'tool';
  id: string;
  name: string;
  /** Все интеграции блока (API авторизации = auth + rasp + academic). */
  ids?: string[];
}

@Injectable()
export class IntegrationsStore {
  private readonly api = inject(IntegrationsApi);
  private readonly sessionStore = inject(SessionStore);

  readonly items = signal<IntegrationView[]>([]);
  readonly loading = signal<boolean>(true);
  readonly error = signal<string | null>(null);
  readonly searchQuery = signal<string>('');
  readonly selectedTool = signal<ToolView | null>(null);
  readonly selectedIntegration = signal<IntegrationView['integration'] | null>(null);
  readonly selectedIntegrationDetails = computed(() => {
    const id = this.selectedIntegration()?.id;
    if (!id) return null;
    const group = groupIntegrations(this.items()).find((item) => item.integration.id === id);
    return group ? integrationGroupView(group) : null;
  });
  readonly savingLimits = signal<boolean>(false);
  readonly busyIntegrations = signal<ReadonlySet<string>>(new Set<string>());
  readonly busyTools = signal<ReadonlySet<string>>(new Set<string>());
  readonly toggleError = signal<string | null>(null);
  readonly pendingDisable = signal<PendingDisable | null>(null);
  readonly submittingDisable = signal<boolean>(false);
  readonly disabledToastItem = signal<{
    name: string;
    type: 'integration' | 'tool';
    id: string;
    ids?: string[];
  } | null>(null);

  readonly canChange = computed(() => this.sessionStore.canChange());
  readonly filteredItems = computed(() => filterIntegrations(this.items(), this.searchQuery()));

  loadCatalog(): void {
    this.loading.set(true);
    this.error.set(null);
    this.api.list().subscribe({
      next: (res) => {
        this.items.set(res);
        this.loading.set(false);
        this.autoSelectDefaultTool(res);
      },
      error: (err) => {
        this.error.set(err.message || 'Error');
        this.loading.set(false);
      },
    });
  }

  private autoSelectDefaultTool(list: IntegrationView[]): void {
    if (this.selectedTool()) return;
    const selection = defaultSelection(list);
    if (selection) {
      this.selectedTool.set(selection.tool);
      this.selectedIntegration.set(selection.integration);
    }
  }

  onToolSelect(event: { tool: ToolView; integration: IntegrationView['integration'] }): void {
    this.selectedTool.set(event.tool);
    this.selectedIntegration.set(event.integration);
  }

  onIntegrationSelect(item: IntegrationView): void {
    this.selectedTool.set(null);
    this.selectedIntegration.set(item.integration);
  }

  onIntegToggle(event: { integration: IntegrationStatus; integrations?: IntegrationStatus[]; enabled: boolean }): void {
    const ids = event.integrations?.length ? event.integrations.map((item) => item.id) : [event.integration.id];
    if (ids.some((id) => this.busyIntegrations().has(id))) return;
    if (!event.enabled) {
      this.pendingDisable.set({ type: 'integration', id: event.integration.id, name: event.integration.title, ids });
      return;
    }
    this.toggleError.set(null);
    this.markIntegrationsBusy(ids, true);
    this.setIntegrationsEnabled(ids, true, undefined,
      () => this.markIntegrationsBusy(ids, false),
      () => {
        this.markIntegrationsBusy(ids, false);
        this.toggleError.set(event.integration.title);
      });
  }

  onToolToggle(event: { tool: ToolView; enabled: boolean }): void {
    const name = event.tool.name;
    if (this.busyTools().has(name)) return;
    if (!event.enabled) {
      this.pendingDisable.set({ type: 'tool', id: name, name });
      return;
    }
    this.toggleError.set(null);
    this.busyTools.update((set) => setBusy(set, name, true));
    this.api.updateToolState(name, { enabled: true }).subscribe({
      next: (updated) => {
        this.replaceTool(updated);
        this.busyTools.update((set) => setBusy(set, name, false));
      },
      error: () => {
        this.busyTools.update((set) => setBusy(set, name, false));
        this.toggleError.set(event.tool.name);
      },
    });
  }

  confirmDisable(reason: string): void {
    const p = this.pendingDisable();
    if (!p) return;
    this.toggleError.set(null);
    this.submittingDisable.set(true);
    const close = () => {
      this.submittingDisable.set(false);
      this.pendingDisable.set(null);
    };
    const failed = () => {
      close();
      this.toggleError.set(p.name);
    };
    if (p.type === 'integration') {
      const ids = p.ids?.length ? p.ids : [p.id];
      this.markIntegrationsBusy(ids, true);
      this.setIntegrationsEnabled(ids, false, reason, () => {
        this.markIntegrationsBusy(ids, false);
        close();
        this.disabledToastItem.set({ name: p.name, type: p.type, id: p.id, ids: p.ids });
      }, () => {
        this.markIntegrationsBusy(ids, false);
        failed();
      });
      return;
    }
    this.markToolBusy(p.id, true);
    this.api.updateToolState(p.id, { enabled: false, reason }).subscribe({
      next: (updated) => this.replaceTool(updated),
      error: () => {
        this.markToolBusy(p.id, false);
        failed();
      },
      complete: () => {
        this.markToolBusy(p.id, false);
        close();
        this.disabledToastItem.set({ name: p.name, type: p.type, id: p.id });
      },
    });
  }

  undoDisable(): void {
    const item = this.disabledToastItem();
    if (!item) return;
    this.toggleError.set(null);
    if (item.type === 'integration') {
      const ids = item.ids?.length ? item.ids : [item.id];
      this.markIntegrationsBusy(ids, true);
      this.setIntegrationsEnabled(ids, true, undefined, () => {
        this.markIntegrationsBusy(ids, false);
        this.disabledToastItem.set(null);
      }, () => {
        this.markIntegrationsBusy(ids, false);
        this.toggleError.set(item.name);
      });
      return;
    }
    this.markToolBusy(item.id, true);
    this.api.updateToolState(item.id, { enabled: true }).subscribe({
      next: (updated) => this.replaceTool(updated),
      error: () => {
        this.markToolBusy(item.id, false);
        this.toggleError.set(item.name);
      },
      complete: () => {
        this.markToolBusy(item.id, false);
        this.disabledToastItem.set(null);
      },
    });
  }

  onSaveLimits(change: LimitsChange): void {
    const t = this.selectedTool();
    if (!t) return;
    this.savingLimits.set(true);
    this.api.updateToolLimits(t.name, change).subscribe({
      next: (updated) => {
        this.savingLimits.set(false);
        this.replaceTool(updated);
      },
      error: () => this.savingLimits.set(false),
    });
  }

  onResetLimits(): void {
    this.onSaveLimits({ cacheTtlSeconds: null, timeoutMs: null, ratePerMinute: null });
  }

  private markIntegrationsBusy(ids: string[], busy: boolean): void {
    this.busyIntegrations.update((set) => {
      let next: ReadonlySet<string> = set;
      for (const id of ids) next = setBusy(next, id, busy);
      return next;
    });
  }

  private markToolBusy(name: string, busy: boolean): void {
    this.busyTools.update((set) => setBusy(set, name, busy));
  }

  /** У блока «API авторизации ТПУ» один переключатель, а в каталоге — несколько интеграций. */
  private setIntegrationsEnabled(ids: string[], enabled: boolean, reason: string | undefined,
                                 done: () => void, failed: () => void): void {
    const body = reason === undefined ? { enabled } : { enabled, reason };
    const next = (index: number): void => {
      if (index >= ids.length) {
        done();
        return;
      }
      this.api.updateIntegrationState(ids[index]!, body).subscribe({
        next: (updated) => {
          this.items.update((list) => replaceIntegration(list, updated));
          this.syncSelectedIntegration();
        },
        error: () => failed(),
        complete: () => next(index + 1),
      });
    };
    next(0);
  }

  private replaceTool(updated: ToolView): void {
    this.items.update((list) => replaceTool(list, updated));
    if (this.selectedTool()?.name === updated.name) {
      this.selectedTool.set(updated);
    }
  }

  private syncSelectedIntegration(): void {
    const selected = this.selectedIntegration();
    if (!selected) return;
    const group = groupIntegrations(this.items()).find((item) => item.integration.id === selected.id);
    if (group) this.selectedIntegration.set(group.integration);
  }
}
