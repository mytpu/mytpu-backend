import { Component, input, output, signal } from '@angular/core';
import { TPipe } from '../../../core/i18n/t.pipe';
import { BadgeComponent } from '../../../ui/badge/badge.component';
import { ButtonComponent } from '../../../ui/button/button.component';
import { IconComponent } from '../../../ui/icon/icon.component';
import { KeyEventView } from './key-events.model';

export interface SuspendedKeyInfo {
  id: string;
  owner: string;
  prefix: string;
}

@Component({
  selector: 'app-key-events-alarm',
  standalone: true,
  imports: [TPipe, BadgeComponent, ButtonComponent, IconComponent],
  template: `
    <div class="alarm-box">
      <div class="alarm-head">
        <app-icon name="alert" [size]="18" class="alarm-icon" />
        <span class="alarm-title">{{ 'mcp.events.alarmHead' | t }}</span>
        <app-button kind="ghost" size="sm" icon="target" (btnClick)="selectGroup.emit(decoyEvent().clientId)">
          {{ 'mcp.events.alarmBtnGroup' | t }}
        </app-button>
        <app-button
          kind="outline"
          size="sm"
          [icon]="actionsOpen() ? 'chevDown' : 'chevRight'"
          (btnClick)="toggleActions()"
        >
          {{ 'mcp.events.alarmActions' | t }}
        </app-button>
      </div>

      <dl class="alarm-facts">
        <div class="fact">
          <dt>{{ 'mcp.events.alarmFieldTrap' | t }}</dt>
          <dd>{{ decoyEvent().owner || decoyEvent().clientId }}</dd>
        </div>
        <div class="fact">
          <dt>{{ 'mcp.events.alarmFieldWhere' | t }}</dt>
          <dd><code>{{ decoyEvent().network || '—' }}</code></dd>
        </div>
        <div class="fact">
          <dt>{{ 'mcp.events.alarmFieldWhen' | t }}</dt>
          <dd>{{ formatTime(decoyEvent().at) }}</dd>
        </div>
      </dl>

      <p class="alarm-desc">{{ 'mcp.events.alarmDesc' | t }}</p>

      @if (suspendedKeys().length > 0) {
        <div class="alarm-keys">
          <span class="keys-title">{{ 'mcp.events.alarmSuspendedTitle' | t }}</span>
          @for (k of suspendedKeys(); track k.id) {
            <span class="key-chip">
              <app-badge kind="danger" [bordered]="false">{{ 'mcp.events.alarmSuspendedBadge' | t }}</app-badge>
              <span class="key-owner">{{ k.owner }}</span>
              <code class="key-pref">{{ k.prefix }}</code>
            </span>
          }
        </div>
      }

      @if (actionsOpen()) {
        <div class="alarm-actions">
          <div class="actions-title">{{ 'mcp.events.alarmTodoTitle' | t }}</div>
          <div class="todo-list">
            @for (todo of todos; track todo.idx) {
              <label class="todo-item">
                <input
                  type="checkbox"
                  class="todo-check"
                  [checked]="checkedItems().has(todo.idx)"
                  (change)="toggleTodo(todo.idx)"
                />
                <span class="todo-label" [class.checked]="checkedItems().has(todo.idx)">
                  {{ todo.key | t }}
                </span>
              </label>
            }
          </div>
        </div>
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }
    .alarm-box {
      background: transparent;
      border: 2px solid #E11D2E;
      border-radius: var(--radius-card);
      padding: var(--space-3) var(--space-4);
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
      box-sizing: border-box;
    }
    .alarm-head {
      display: flex;
      align-items: center;
      gap: var(--space-2);
    }
    .alarm-icon { color: var(--danger-text); flex-shrink: 0; }
    .alarm-title { font-size: 14px; font-weight: 700; color: var(--danger-text); flex: 1; }
    .alarm-facts { display: flex; flex-wrap: wrap; gap: 4px 24px; margin: 0; padding-left: 26px; }
    .fact { display: flex; align-items: baseline; gap: 6px; }
    .fact dt { font-size: 12px; color: var(--text-secondary); }
    .fact dd { margin: 0; font-size: 13px; font-weight: 600; color: var(--text-primary); }
    /* Адрес — без моноширинного: в нём нули с точкой */
    .fact code { font-family: var(--font-sans); font-size: 12px; font-weight: 600; font-variant-numeric: tabular-nums; }
    .alarm-desc { margin: 0; padding-left: 26px; font-size: 12px; color: var(--text-secondary); line-height: 1.45; }
    .alarm-keys { display: flex; flex-wrap: wrap; align-items: center; gap: 6px; padding-left: 26px; }
    .keys-title { font-size: 12px; color: var(--text-secondary); }
    .key-chip { display: inline-flex; align-items: center; gap: 6px; }
    .key-owner { font-size: 13px; font-weight: 600; color: var(--text-primary); }
    .key-pref { font-family: var(--font-mono); font-size: 12px; color: var(--text-secondary); }
    .alarm-actions {
      display: flex;
      flex-direction: column;
      gap: 6px;
      margin-top: 2px;
      padding: 10px 12px;
      background: var(--bg-tile);
      border-radius: var(--radius-tile);
    }
    .actions-title { font-size: 12px; font-weight: 700; color: var(--text-primary); }
    .todo-list { display: flex; flex-direction: column; gap: 6px; }
    .todo-item { display: flex; align-items: center; gap: var(--space-2); cursor: pointer; user-select: none; }
    .todo-check { accent-color: var(--green-action); width: 16px; height: 16px; cursor: pointer; }
    .todo-label { font-size: 13px; font-weight: 500; color: var(--text-primary); line-height: 1.3; }
    .todo-label.checked { text-decoration: line-through; color: var(--text-muted); }
  `,
})
export class KeyEventsAlarmComponent {
  readonly decoyEvent = input.required<KeyEventView>();
  readonly suspendedKeys = input<SuspendedKeyInfo[]>([]);

  readonly selectGroup = output<string>();

  readonly checkedItems = signal<Set<number>>(new Set([1]));
  readonly actionsOpen = signal(false);

  toggleActions(): void {
    this.actionsOpen.update((v) => !v);
  }

  readonly todos = [
    { idx: 1, key: 'mcp.events.alarmTodo1' },
    { idx: 2, key: 'mcp.events.alarmTodo2' },
    { idx: 3, key: 'mcp.events.alarmTodo3' },
    { idx: 4, key: 'mcp.events.alarmTodo4' },
  ];

  toggleTodo(idx: number): void {
    const cur = new Set(this.checkedItems());
    if (cur.has(idx)) {
      cur.delete(idx);
    } else {
      cur.add(idx);
    }
    this.checkedItems.set(cur);
  }

  formatTime(iso: string): string {
    const d = new Date(iso);
    return `${d.toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit' })} ${d.toLocaleTimeString('ru-RU', { hour: '2-digit', minute: '2-digit' })}`;
  }
}
