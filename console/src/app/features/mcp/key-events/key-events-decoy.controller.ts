import { computed, inject, Injectable, signal } from '@angular/core';
import { I18n } from '../../../core/i18n/i18n.service';
import { SessionStore } from '../../../core/session/session.store';
import { IssuedKey, KeyView } from '../keys/keys.model';
import { KeyEventsApi } from './key-events.api';

/** Группа ловушки и создание новой ловушки: выбор, участники, одноразовый ключ. */
@Injectable()
export class KeyEventsDecoyController {
  private readonly api = inject(KeyEventsApi);
  private readonly i18n = inject(I18n);
  private readonly sessionStore = inject(SessionStore);

  readonly allKeys = signal<KeyView[]>([]);
  readonly selectedDecoyId = signal<string | null>(null);
  readonly decoyGroupMembers = signal<string[]>([]);
  readonly showAddMemberDialog = signal<boolean>(false);
  readonly showCreateDecoyDialog = signal<boolean>(false);
  readonly creatingDecoy = signal<boolean>(false);
  readonly submitting = signal<boolean>(false);
  readonly createdDecoy = signal<{ issued: IssuedKey; owner: string } | null>(null);
  readonly actionError = signal<string | null>(null);

  readonly canChange = computed(() => this.sessionStore.canChange());
  readonly availableKeysToAdd = computed(() => {
    const members = new Set(this.decoyGroupMembers());
    return this.allKeys().filter((k) => !k.decoy && !members.has(k.id));
  });

  setAllKeys(keys: KeyView[]): void {
    this.allKeys.set(keys);
  }

  selectDecoy(decoyId: string): void {
    this.selectedDecoyId.set(decoyId);
    this.api.getDecoyGroup(decoyId).subscribe({
      next: (g) => this.decoyGroupMembers.set(g.members || []),
      error: () => this.decoyGroupMembers.set([]),
    });
  }

  removeDecoyMember(memberId: string): void {
    const decoyId = this.selectedDecoyId();
    if (!decoyId || !this.canChange()) return;
    const next = this.decoyGroupMembers().filter((id) => id !== memberId);
    this.api.updateDecoyGroup(decoyId, next).subscribe((g) => this.decoyGroupMembers.set(g.members));
  }

  addDecoyMember(memberId: string): void {
    const decoyId = this.selectedDecoyId();
    if (!decoyId || !this.canChange()) return;
    const next = [...this.decoyGroupMembers(), memberId];
    this.submitting.set(true);
    this.actionError.set(null);
    this.api.updateDecoyGroup(decoyId, next).subscribe({
      next: (g) => {
        this.decoyGroupMembers.set(g.members);
        this.submitting.set(false);
        this.showAddMemberDialog.set(false);
      },
      error: () => this.submitting.set(false),
    });
  }

  createDecoy(owner: string): void {
    if (!this.canChange() || this.creatingDecoy()) return;
    this.creatingDecoy.set(true);
    this.actionError.set(null);
    this.api.createDecoy(owner).subscribe({
      next: (issued) => {
        this.creatingDecoy.set(false);
        this.showCreateDecoyDialog.set(false);
        this.createdDecoy.set({ issued, owner });
        this.api.getAllKeys().subscribe((keys) => {
          this.allKeys.set(keys);
          this.selectDecoy(issued.clientId);
        });
      },
      error: () => {
        this.creatingDecoy.set(false);
        this.showCreateDecoyDialog.set(false);
        this.actionError.set(this.i18n.t('mcp.events.errorCreateDecoy'));
      },
    });
  }
}
