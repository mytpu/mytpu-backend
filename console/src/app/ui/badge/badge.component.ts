import { Component, input } from '@angular/core';

export type BadgeKind = 'ok' | 'info' | 'warn' | 'danger' | 'neutral' | 'graphite';

@Component({
  selector: 'app-badge',
  standalone: true,
  template: `
    <span [class]="'badge ' + kind()" [class.is-flat]="!bordered()">
      @if (dot()) {
        <span class="dot"></span>
      }
      <ng-content />
    </span>
  `,
  styles: `
    :host {
      display: inline-flex;
    }
    .badge {
      display: inline-flex;
      align-items: center;
      gap: 6px;
      padding: 2px 10px;
      border-radius: var(--radius-pill);
      font-size: 12px;
      font-weight: 600;
      line-height: 1.2;
      white-space: nowrap;
      /* Сплошная обводка своего цвета, на пиксель жирнее */
      border: 2px solid currentColor;
      /* Текст и обводка чуть ярче: поднимаем насыщенность, не меняя светлоту */
      filter: saturate(1.35);
    }
    /* Плоский вариант — без обводки (журнал вызовов и подобные таблицы) */
    .badge.is-flat {
      border: 0;
      padding: 3px 10px;
    }
    .dot {
      width: 6px;
      height: 6px;
      border-radius: var(--radius-pill);
      background-color: currentColor;
    }

    /* Фон у статусных капсул убран: остаются только пунктирная обводка и текст */
    .badge.ok {
      background: transparent;
      color: var(--green-text);
    }
    .badge.info {
      background: transparent;
      color: var(--info-text);
    }
    .badge.warn {
      background: transparent;
      /* Ярче и оранжевее, чем токен: капсулы должны читаться как предупреждение */
      color: #EA580C;
    }
    :host-context(:root[data-theme='dark']) .badge.warn { color: #FB923C; }
    .badge.danger {
      background: transparent;
      color: var(--danger-text);
    }
    .badge.neutral {
      background: transparent;
      color: var(--text-secondary);
    }
    .badge.graphite {
      background: var(--graphite-bg);
      color: var(--graphite-text);
    }
  `,
})
export class BadgeComponent {
  readonly kind = input<BadgeKind>('neutral');
  readonly dot = input<boolean>(false);
  readonly bordered = input<boolean>(true);
}
