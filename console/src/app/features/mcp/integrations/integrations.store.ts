import { computed, inject, Injectable, signal, WritableSignal } from '@angular/core';
import { SessionStore } from '../../../core/session/session.store';
import { IntegrationsApi } from './integrations.api';
import { IntegrationView, LimitsChange, ToolView } from './integrations.model';
import {
  defaultSelection,
  filterIntegrations,
  replaceIntegration,
  replaceTool,
  setBusy,
} from './integrations.view';

export interface PendingDisable {
  type: 'integration' | 'tool';
  id: string;
  name: string;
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
    return id ? this.items().find((item) => item.integration.id === id) ?? null : null;
  });
  readonly savingLimits = signal<boolean>(false);
  readonly busyIntegrations = signal<ReadonlySet<string>>(new Set<string>());
  readonly busyTools = signal<ReadonlySet<string>>(new Set<string>());
  readonly toggleError = signal<string | null>(null);
  readonly pendingDisable = signal<PendingDisable | null>(null);
  readonly submittingDisable = signal<boolean>(false);
  readonly disabledToastItem = signal<{ name: string; type: 'integration' | 'tool'; id: string } | null>(null);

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

  onIntegToggle(event: { integration: IntegrationView['integration']; enabled: boolean }): void {
    const id = event.integration.id;
    if (this.busyIntegrations().has(id)) return;
    if (!event.enabled) {
      this.pendingDisable.set({ type: 'integration', id, name: event.integration.title });
      return;
    }
    this.toggleError.set(null);
    this.busyIntegrations.update((set) => setBusy(set, id, true));
    this.api.updateIntegrationState(id, { enabled: true }).subscribe({
      next: (updated) => {
        this.items.update((list) => replaceIntegration(list, updated));
        this.syncSelectedIntegration(updated);
        this.busyIntegrations.update((set) => setBusy(set, id, false));
      },
      error: () => {
        this.busyIntegrations.update((set) => setBusy(set, id, false));
        this.toggleError.set(event.integration.title);
      },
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
    this.setEnabled(p.type, p.id, false, reason, () => {
      this.submittingDisable.set(false);
      this.pendingDisable.set(null);
      this.disabledToastItem.set({ name: p.name, type: p.type, id: p.id });
    }, () => {
      this.submittingDisable.set(false);
      this.pendingDisable.set(null);
      this.toggleError.set(p.name);
    });
  }

  undoDisable(): void {
    const item = this.disabledToastItem();
    if (!item) return;
    this.toggleError.set(null);
    this.setEnabled(item.type, item.id, true, undefined, () => this.disabledToastItem.set(null),
      () => this.toggleError.set(item.name));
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

  /** Включить или выключить интеграцию либо инструмент и обновить строку в дереве. */
  private setEnabled(type: PendingDisable['type'], id: string, enabled: boolean, reason: string | undefined,
                     done: () => void, failed?: () => void): void {
    const body = reason === undefined ? { enabled } : { enabled, reason };
    const busy: WritableSignal<ReadonlySet<string>> =
      type === 'integration' ? this.busyIntegrations : this.busyTools;
    busy.update((set) => setBusy(set, id, true));
    if (type === 'integration') {
      this.api.updateIntegrationState(id, body).subscribe({
        next: (updated) => {
          this.items.update((list) => replaceIntegration(list, updated));
          this.syncSelectedIntegration(updated);
          busy.update((set) => setBusy(set, id, false));
          done();
        },
        error: () => {
          busy.update((set) => setBusy(set, id, false));
          failed?.();
        },
      });
    } else {
      this.api.updateToolState(id, body).subscribe({
        next: (updated) => {
          this.replaceTool(updated);
          busy.update((set) => setBusy(set, id, false));
          done();
        },
        error: () => {
          busy.update((set) => setBusy(set, id, false));
          failed?.();
        },
      });
    }
  }

  private replaceTool(updated: ToolView): void {
    this.items.update((list) => replaceTool(list, updated));
    if (this.selectedTool()?.name === updated.name) {
      this.selectedTool.set(updated);
    }
  }

  private syncSelectedIntegration(updated: IntegrationView): void {
    if (this.selectedIntegration()?.id === updated.integration.id) {
      this.selectedIntegration.set(updated.integration);
    }
  }
}
