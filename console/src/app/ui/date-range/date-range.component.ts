import { Component, ElementRef, computed, input, output, signal, viewChild } from '@angular/core';
import { CdkConnectedOverlay, CdkOverlayOrigin, ConnectedPosition } from '@angular/cdk/overlay';
import { TPipe } from '../../core/i18n/t.pipe';
import { ButtonComponent } from '../button/button.component';
import { IconComponent } from '../icon/icon.component';

export interface DateRange {
  from: Date;
  to: Date;
}

interface CalendarDay {
  date: Date;
  key: string;
  label: string;
  day: number;
  inMonth: boolean;
  isToday: boolean;
  isEdge: boolean;
  isStart: boolean;
  isEnd: boolean;
  isSingle: boolean;
  isInRange: boolean;
}

const WEEKDAY_KEYS = [
  'dateRange.weekdays.mon',
  'dateRange.weekdays.tue',
  'dateRange.weekdays.wed',
  'dateRange.weekdays.thu',
  'dateRange.weekdays.fri',
  'dateRange.weekdays.sat',
  'dateRange.weekdays.sun',
];

let nextId = 0;

/** Выбор периода календарём: клик задаёт начало, второй клик — конец; без конца период считается одним днём. */
@Component({
  selector: 'app-date-range',
  standalone: true,
  imports: [CdkConnectedOverlay, CdkOverlayOrigin, TPipe, ButtonComponent, IconComponent],
  templateUrl: './date-range.component.html',
  styleUrl: './date-range.component.css',
})
export class DateRangeComponent {
  readonly from = input.required<Date>();
  readonly to = input.required<Date>();
  readonly ariaLabel = input<string | null>(null);
  readonly rangeChange = output<DateRange>();

  readonly id = `app-date-range-${nextId++}`;
  readonly open = signal(false);
  readonly viewMonth = signal(startOfMonth(new Date()));
  readonly draftFrom = signal<Date | null>(null);
  readonly draftTo = signal<Date | null>(null);
  readonly error = signal<string | null>(null);
  readonly triggerWidth = signal(0);
  readonly weekdays = WEEKDAY_KEYS;
  private readonly trigger = viewChild.required<ElementRef<HTMLButtonElement>>('trigger');

  readonly positions: ConnectedPosition[] = [
    { originX: 'start', originY: 'bottom', overlayX: 'start', overlayY: 'top', offsetY: 6 },
    { originX: 'start', originY: 'top', overlayX: 'start', overlayY: 'bottom', offsetY: -6 },
    { originX: 'end', originY: 'bottom', overlayX: 'end', overlayY: 'top', offsetY: 6 },
  ];

  readonly label = computed(() => `${formatDateTime(this.from())} — ${formatDateTime(this.to())}`);
  readonly monthLabel = computed(() => {
    const text = this.viewMonth().toLocaleDateString('ru-RU', { month: 'long', year: 'numeric' });
    return text.charAt(0).toUpperCase() + text.slice(1);
  });
  readonly days = computed<CalendarDay[]>(() => {
    const month = this.viewMonth();
    const first = startOfMonth(month);
    const start = addDays(first, -((first.getDay() + 6) % 7));
    const rawFrom = this.draftFrom();
    const rawTo = this.draftTo();
    const from = rawFrom && rawTo && rawFrom.getTime() > rawTo.getTime() ? rawTo : rawFrom;
    const to = rawFrom && rawTo && rawFrom.getTime() > rawTo.getTime() ? rawFrom : rawTo;
    const single = from !== null && to !== null && sameDay(from, to);
    const today = startOfDay(new Date());
    return Array.from({ length: 42 }, (_, i) => {
      const date = addDays(start, i);
      const time = date.getTime();
      const isStart = from !== null && sameDay(date, from) && !single;
      const isEnd = to !== null && sameDay(date, to) && !single;
      return {
        date,
        key: `${date.getFullYear()}-${date.getMonth()}-${date.getDate()}`,
        label: formatDay(date),
        day: date.getDate(),
        inMonth: date.getMonth() === month.getMonth() && date.getFullYear() === month.getFullYear(),
        isToday: sameDay(date, today),
        isEdge: isStart || isEnd || single,
        isStart,
        isEnd,
        isSingle: single && sameDay(date, from),
        isInRange: from !== null && to !== null && time >= from.getTime() && time <= to.getTime(),
      };
    });
  });

  show(): void {
    const from = this.from();
    this.draftFrom.set(startOfDay(from));
    this.draftTo.set(startOfDay(this.to()));
    this.viewMonth.set(startOfMonth(from));
    this.error.set(null);
    this.triggerWidth.set(this.trigger().nativeElement.getBoundingClientRect().width);
    this.open.set(true);
  }

  toggle(): void {
    if (this.open()) this.close();
    else this.show();
  }

  close(): void {
    if (!this.open()) return;
    this.open.set(false);
    this.error.set(null);
  }

  outsideClick(event: MouseEvent): void {
    if (!this.trigger().nativeElement.contains(event.target as Node)) this.close();
  }

  shiftMonth(delta: number): void {
    const month = this.viewMonth();
    this.viewMonth.set(new Date(month.getFullYear(), month.getMonth() + delta, 1));
  }

  pick(day: Date): void {
    const picked = startOfDay(day);
    const from = this.draftFrom();
    if (!from || this.draftTo()) {
      this.draftFrom.set(picked);
      this.draftTo.set(null);
    } else {
      const earlier = picked.getTime() < from.getTime();
      this.draftFrom.set(earlier ? picked : from);
      this.draftTo.set(earlier ? from : picked);
    }
    this.error.set(null);
    if (picked.getMonth() !== this.viewMonth().getMonth() || picked.getFullYear() !== this.viewMonth().getFullYear()) {
      this.viewMonth.set(startOfMonth(picked));
    }
  }

  apply(): void {
    const from = this.draftFrom();
    if (!from) {
      this.error.set('dateRange.pickStart');
      return;
    }
    const to = this.draftTo() ?? from;
    const start = from.getTime() <= to.getTime() ? from : to;
    const end = from.getTime() <= to.getTime() ? to : from;
    this.error.set(null);
    this.rangeChange.emit({ from: startOfDay(start), to: endOfDay(end) });
    this.open.set(false);
  }
}

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}

function endOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate(), 23, 59, 59, 999);
}

function startOfMonth(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), 1);
}

function addDays(date: Date, days: number): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate() + days);
}

function sameDay(a: Date, b: Date): boolean {
  return a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate();
}

function two(value: number): string {
  return String(value).padStart(2, '0');
}

function formatDay(date: Date): string {
  return `${two(date.getDate())}.${two(date.getMonth() + 1)}.${date.getFullYear()}`;
}

function formatDateTime(date: Date): string {
  return `${formatDay(date)} ${two(date.getHours())}:${two(date.getMinutes())}`;
}
