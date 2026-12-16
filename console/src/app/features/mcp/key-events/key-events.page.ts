import { Component, computed, DestroyRef, inject, OnInit, signal } from '@angular/core';
import { forkJoin } from 'rxjs';
import { TPipe } from '../../../core/i18n/t.pipe';
import { I18n } from '../../../core/i18n/i18n.service';
import { SessionStore } from '../../../core/session/session.store';
import { SkeletonComponent } from '../../../ui/skeleton/skeleton.component';
import { EmptyStateComponent } from '../../../ui/empty-state/empty-state.component';
import { ResumeRequest } from '../keys/keys.model';
import { ResumeDialogComponent } from '../keys/resume-dialog.component';
import { KeyCreatedDialogComponent } from '../key-created/key-created-dialog.component';
import { KeyEventsApi } from './key-events.api';
import {
  countEvents,
  ExpiringKeyView,
  findDecoyEvent,
  KeyEventView,
  mergeDecoyKeys,
  suspendedGroupKeys,
} from './key-events.model';
import { KeyEventsStatsComponent } from './key-events-stats.component';
import { KeyEventsAlarmComponent } from './key-events-alarm.component';
import { KeyEventsFeedComponent } from './key-events-feed.component';
import { KeyEventsSidebarComponent } from './key-events-sidebar.component';
import { AddDecoyMemberDialogComponent } from './add-decoy-member-dialog.component';
import { CreateDecoyDialogComponent } from './create-decoy-dialog.component';
import { KeyEventsDecoyController } from './key-events-decoy.controller';

@Component({
  selector: 'app-key-events-page',
  standalone: true,
  imports: [
    TPipe, SkeletonComponent, EmptyStateComponent, KeyEventsStatsComponent,
    KeyEventsAlarmComponent, KeyEventsFeedComponent, KeyEventsSidebarComponent,
    ResumeDialogComponent, AddDecoyMemberDialogComponent,
    KeyCreatedDialogComponent, CreateDecoyDialogComponent,
  ],
  providers: [KeyEventsDecoyController],
  templateUrl: './key-events.page.html',
  styleUrl: './key-events.page.css',
})
export class KeyEventsPage implements OnInit {
  private readonly api = inject(KeyEventsApi);
  private readonly i18n = inject(I18n);
  private readonly destroyRef = inject(DestroyRef);
  private readonly sessionStore = inject(SessionStore);
  readonly decoy = inject(KeyEventsDecoyController);

  readonly events = signal<KeyEventView[]>([]);
  readonly expiringKeys = signal<ExpiringKeyView[]>([]);
  readonly loading = signal<boolean>(true);
  readonly error = signal<string | null>(null);
  readonly submitting = signal<boolean>(false);
  readonly highlightedIds = signal<Set<number>>(new Set());
  readonly highlightDecoyGroup = signal<boolean>(false);
  private readonly knownEventIds = new Set<number>();

  readonly eventTypeFilter = signal<string>('all');
  readonly searchQuery = signal<string>('');
  readonly resumingKey = signal<{ id: string; owner: string } | null>(null);

  readonly canChange = computed(() => this.sessionStore.canChange());
  readonly decoyEvent = computed(() => findDecoyEvent(this.events()));
  readonly decoyCount = computed(() => countEvents(this.events(), 'key.decoy_used'));
  readonly groupSuspendedCount = computed(() => countEvents(this.events(), 'key.group_suspended'));
  readonly inactiveCount = computed(() => countEvents(this.events(), 'key.inactive_suspended'));
  readonly otherSuspendedCount = computed(
    () => countEvents(this.events(), 'key.suspended', 'key.foreign_country'),
  );
  readonly suspendedCount = computed(
    () => this.groupSuspendedCount() + this.inactiveCount() + this.otherSuspendedCount(),
  );
  readonly selfRotatedCount = computed(() => countEvents(this.events(), 'key.self_rotated'));
  readonly expiringCount = computed(() => this.expiringKeys().length);
  readonly decoyPlace = computed(() => this.decoyEvent()?.owner || '');

  readonly decoyKeys = computed(() => mergeDecoyKeys(this.decoy.allKeys(), this.events()));
  readonly suspendedGroupKeys = computed(() => suspendedGroupKeys(this.events(), this.decoy.allKeys()));

  ngOnInit(): void {
    this.loadInitialData();
    const timer = setInterval(() => this.pollEvents(), 30000);
    this.destroyRef.onDestroy(() => clearInterval(timer));
  }

  loadInitialData(): void {
    this.loading.set(true);
    this.error.set(null);
    forkJoin({
      events: this.api.getEvents(),
      expiring: this.api.getExpiring(),
      keys: this.api.getAllKeys(),
    }).subscribe({
      next: ({ events, expiring, keys }) => {
        for (const e of events) this.knownEventIds.add(e.id);
        this.events.set(events);
        this.expiringKeys.set(expiring);
        this.decoy.setAllKeys(keys);
        this.loading.set(false);
        const triggered = events.find((e) => e.event === 'key.decoy_used');
        const defaultId = triggered?.clientId || keys.find((k) => k.decoy)?.id;
        if (defaultId) this.decoy.selectDecoy(defaultId);
      },
      error: () => {
        this.error.set(this.i18n.t('mcp.events.error'));
        this.loading.set(false);
      },
    });
  }

  pollEvents(): void {
    forkJoin({ events: this.api.getEvents(), expiring: this.api.getExpiring() }).subscribe({
      next: ({ events, expiring }) => {
        const newIds = new Set<number>();
        for (const e of events) {
          if (!this.knownEventIds.has(e.id)) {
            newIds.add(e.id);
            this.knownEventIds.add(e.id);
          }
        }
        if (newIds.size > 0) {
          this.highlightedIds.set(newIds);
          setTimeout(() => this.highlightedIds.set(new Set()), 1000);
        }
        this.events.set(events);
        this.expiringKeys.set(expiring);
      },
    });
  }

  onSelectDecoyGroup(decoyId: string): void {
    this.decoy.selectDecoy(decoyId);
    this.highlightDecoyGroup.set(true);
    setTimeout(() => this.highlightDecoyGroup.set(false), 1000);
    const reduced = typeof window !== 'undefined' && window.matchMedia('(prefers-reduced-motion: reduce)').matches;
    document.getElementById('decoy-group-card')?.scrollIntoView({
      behavior: reduced ? 'auto' : 'smooth',
      block: 'start',
    });
  }

  openResume(item: { id?: string | number; clientId?: string; owner?: string }): void {
    const id = item.clientId || (typeof item.id === 'string' ? item.id : undefined);
    if (id && this.canChange()) this.resumingKey.set({ id, owner: item.owner || id });
  }

  submitResume(req: ResumeRequest): void {
    const target = this.resumingKey();
    if (!target) return;
    this.submitting.set(true);
    this.api.resume(target.id, req).subscribe({
      next: () => {
        this.submitting.set(false);
        this.resumingKey.set(null);
        this.pollEvents();
        this.api.getAllKeys().subscribe((keys) => this.decoy.setAllKeys(keys));
      },
      error: () => this.submitting.set(false),
    });
  }
}
