import { Component, computed, inject, input } from '@angular/core';
import { TPipe } from '../../../core/i18n/t.pipe';
import { I18n } from '../../../core/i18n/i18n.service';
import { LiveNumComponent } from './live-num.component';
import { SeriesPoint } from './overview.model';

@Component({
  selector: 'app-now-tile',
  standalone: true,
  imports: [TPipe, LiveNumComponent],
  template: `
    <div class="now-box">
      <div class="now-head">
        <span class="now-status"><i class="dot dot-ok"></i>{{ 'mcp.overview.nowOk' | t }}</span>
      </div>
      <div class="now-row">
        <span class="now-calls"><app-live-num [value]="totalCalls()" /></span>
        <span class="now-period">{{ 'mcp.overview.callsShort' | t: { period: periodShort() } }}</span>
      </div>
      <div class="now-stats">
        <span class="now-stat">
          <i class="dot dot-err"></i>{{ 'mcp.overview.nowErr' | t }}
          <b><app-live-num [value]="totalErrors()" /></b>
        </span>
        <span class="now-stat">
          {{ 'mcp.overview.nowP95' | t }}<b>{{ p95Overall() }}</b>
        </span>
        <span class="now-stat">
          {{ 'mcp.overview.nowKeys' | t }}<b>{{ activeClientsCount() }}</b>
        </span>
      </div>
      <div class="now-chart">
        <div class="now-scale">
          @for (t of ticks(); track t.value) {
            <span [style.bottom.px]="t.bottom">{{ t.label }}</span>
          }
        </div>
        <div class="now-bars">
          @for (b of bars(); track $index) {
            <div class="now-bar" [style.height.px]="b.px">
              @if (b.errPx > 0) {
                <i class="now-bar-err" [style.height.px]="b.errPx"></i>
              }
              <i class="now-bar-ok" [style.height.px]="b.okPx"></i>
            </div>
          }
          @for (t of ticks(); track t.value) {
            @if (t.value > 0) {
              <i class="now-grid" [style.bottom.px]="t.bottom"></i>
            }
          }
        </div>
      </div>
      <div class="now-axis" [class.is-7d]="is7d()">
        @for (label of axisLabels(); track $index) {
          <span>{{ label }}</span>
        }
      </div>
    </div>
  `,
  styles: `
    :host { display: block; width: 100%; }
    .now-box {
      /* Блеклый фон + тонкая кайма текущего зелёного; текст тёмный, чтобы не было белого на белом */
      --tile-bg: #E6F5EB;
      --tile-line: #0E8A3F;
      --tile-text: #0B5F30;
      --tile-strong: #0A4A28;
      --tile-grid: rgba(11, 122, 55, 0.25);
      background: var(--tile-bg);
      border: 1px solid var(--tile-line);
      border-radius: var(--radius-now);
      padding: 14px 18px;
      display: flex;
      flex-direction: column;
      gap: 4px;
      color: var(--tile-text);
      box-sizing: border-box;
    }
    .now-head { display: flex; align-items: center; }
    .now-status { font-size: 12px; font-weight: 600; display: inline-flex; align-items: center; gap: 7px; }
    /* Точки-маркеры категорий: зелёная — успешные, красная — ошибки */
    .dot { width: 8px; height: 8px; border-radius: 50%; display: block; flex: none; }
    .dot-ok { background: #33D06A; }
    .dot-err { background: #F4403A; align-self: center; }
    .now-row { display: flex; align-items: baseline; gap: var(--space-2); }
    .now-calls { font-size: 34px; font-weight: 800; line-height: 1; color: var(--tile-strong); }
    .now-period { font-size: 14px; font-weight: 600; }
    /* Три отдельных блока вместо слипшейся строки */
    .now-stats {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 6px 20px;
      font-size: 12px;
      font-weight: 600;
      color: var(--tile-text);
    }
    .now-stat { display: inline-flex; align-items: center; gap: 6px; }
    .now-stat b { font-size: 13px; font-weight: 700; color: var(--tile-strong); }
    /* container-type — чтобы зазор между столбцами мог считаться от ширины графика */
    .now-chart { display: flex; align-items: stretch; gap: 8px; container-type: inline-size; }
    /* Шкала слева: пунктир означает измеряемое значение — столько ответов за час */
    .now-scale {
      position: relative;
      flex: none;
      width: 42px;
      height: 56px;
      font-size: 10px;
      font-weight: 500;
    }
    .now-scale span {
      position: absolute;
      right: 0;
      transform: translateY(50%);
      color: var(--tile-text);
      opacity: 0.62;
      white-space: nowrap;
    }
    .now-bars {
      display: flex;
      align-items: flex-end;
      justify-content: space-between;
      gap: 5px;
      /* Адаптивный зазор: на широком экране растёт вместе со столбцами, но не больше 14 px */
      gap: clamp(5px, 0.65cqw, 14px);
      flex: 1;
      min-width: 0;
      height: 56px;
      padding: 10px 8px 0;
      box-sizing: border-box;
      position: relative;
    }
    .now-bar {
      position: relative;
      z-index: 1;
      /* Адаптивная ширина: столбцы делят доступное место, промежутки фиксированы */
      flex: 1;
      min-width: 0;
      display: flex;
      flex-direction: column;
      justify-content: flex-end;
      gap: 1px;
      opacity: 1;
      transition: height var(--dur-slow) var(--ease);
    }
    :host-context(:root[data-theme='dark']) .now-box {
      --tile-bg: #1B3123;
      --tile-line: #3ECF83;
      --tile-text: #9BE8AE;
      --tile-strong: #F4F4F5;
      --tile-grid: rgba(255, 255, 255, 0.32);
    }
    /* Столбец — одна фигура из двух вплотную поставленных частей: зелёной и красной */
    .now-bar-ok {
      display: block;
      width: 100%;
      background-image: none;
      background-color: #33D06A;
    }
    /* Ошибки — доля внутри того же столбца, у основания */
    .now-bar-err {
      display: block;
      width: 100%;
      background-image: none;
      background-color: #F4403A;
    }
    /* Пунктир поверх столбцов */
    .now-grid {
      position: absolute;
      left: 0;
      right: 0;
      height: 0;
      border-top: 1px dashed var(--tile-grid);
      opacity: 1;
      z-index: 0;
      pointer-events: none;
    }
    .now-axis { display: flex; justify-content: space-between; font-size: 11px; font-weight: 500; }
    .now-axis.is-7d span { flex: 1; text-align: center; }
  `,
})
export class NowTileComponent {
  private readonly i18n = inject(I18n);

  readonly mode = input.required<string>();
  readonly totalCalls = input.required<number>();
  readonly periodLabel = input.required<string>();
  readonly totalErrors = input.required<number>();
  readonly errorPercent = input.required<string>();
  readonly p95Overall = input.required<string>();
  readonly activeClientsCount = input.required<number>();
  readonly series = input<SeriesPoint[]>([]);
  readonly hours = input<number>(24);

  readonly is7d = computed(() => this.hours() === 168);

  /** Короткая подпись периода для строки с числом вызовов. */
  readonly periodShort = computed(() => {
    const key =
      this.hours() <= 24
        ? 'mcp.overview.period24hShort'
        : this.hours() <= 168
          ? 'mcp.overview.period7dShort'
          : 'mcp.overview.period30dShort';
    return this.i18n.t(key);
  });

  /** Высота столбца в пикселях и высота сегмента ошибок внутри него. */
  readonly bars = computed(() => {
    const s = this.series();
    if (!s || s.length === 0) return [];
    const max = Math.max(...s.map((p) => p.calls), 0);
    if (max <= 0) return s.map((p) => ({ calls: p.calls, errors: p.errors, px: 2, errPx: 0, okPx: 2 }));
    return s.map((p) => {
      const px = Math.max(2, Math.round((p.calls / max) * 46));
      const share = p.calls > 0 ? p.errors / p.calls : 0;
      // Ошибки — отдельная шапка над столбцом; минимум 6 px, иначе доля в 1 % не видна
      const errPx = p.errors > 0 ? Math.max(1, Math.min(px - 1, Math.max(6, Math.round(share * px)))) : 0;
      // Между шапкой и столбцом — зазор 1 px, он входит в общую высоту
      const okPx = Math.max(0, px - errPx - (errPx > 0 ? 1 : 0));
      return { calls: p.calls, errors: p.errors, px, errPx, okPx };
    });
  });

  /** Пунктирные линии шкалы: значение и его высота от основания графика. */
  readonly ticks = computed<{ value: number; label: string; bottom: number }[]>(() => {
    const s = this.series();
    if (!s || s.length === 0) return [];
    const max = Math.max(...s.map((p) => p.calls), 0);
    if (max <= 0) return [];
    const steps = [10, 20, 25, 50, 100, 200, 250, 500, 1000, 2000, 2500, 5000, 10000, 25000];
    const step = steps.find((st) => max / st <= 3.2) ?? steps[steps.length - 1];
    const out: { value: number; label: string; bottom: number }[] = [{ value: 0, label: '0', bottom: 0 }];
    for (let v = step; v <= max; v += step) {
      out.push({
        value: v,
        label: v.toLocaleString('ru-RU'),
        bottom: Number(((v / max) * 46).toFixed(1)),
      });
    }
    return out;
  });

  readonly axisLabels = computed<string[]>(() => {
    const s = this.series();
    if (!s || s.length === 0) return [];
    const h = this.hours();
    const nowText = this.i18n.t('mcp.overview.axisNow');

    if (h <= 24) {
      const timeFmt = new Intl.DateTimeFormat('ru-RU', { timeZone: 'Asia/Tomsk', hour: '2-digit', minute: '2-digit' });
      const n = s.length;
      if (n === 1) return [nowText];
      const i1 = Math.min(n - 1, Math.round(n * 0.25));
      const i2 = Math.min(n - 1, Math.round(n * 0.5));
      const i3 = Math.min(n - 1, Math.round(n * 0.75));
      return [
        timeFmt.format(new Date(s[0].at)),
        timeFmt.format(new Date(s[i1].at)),
        timeFmt.format(new Date(s[i2].at)),
        timeFmt.format(new Date(s[i3].at)),
        nowText,
      ];
    }

    if (h <= 168) {
      const dayFmt = new Intl.DateTimeFormat('en-US', { timeZone: 'Asia/Tomsk', weekday: 'short' });
      return s.map((p) => this.i18n.t(`mcp.overview.weekday${dayFmt.format(new Date(p.at))}`));
    }

    const dateFmt = new Intl.DateTimeFormat('ru-RU', { timeZone: 'Asia/Tomsk', day: '2-digit', month: '2-digit' });
    const n = s.length;
    if (n <= 5) return s.map((p) => dateFmt.format(new Date(p.at)));
    const count = 5;
    return Array.from({ length: count }, (_, i) => Math.min(n - 1, Math.round((i * (n - 1)) / (count - 1))))
      .map((idx) => dateFmt.format(new Date(s[idx].at)));
  });
}
