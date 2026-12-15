import { DateRange } from '../../../ui/date-range/date-range.component';

export type Period = 'today' | '24h' | '7d' | '30d';

export interface PeriodPreset {
  value: Period;
  labelKey: string;
}

export const PERIOD_PRESETS: PeriodPreset[] = [
  { value: 'today', labelKey: 'mcp.adminAudit.presetToday' },
  { value: '24h', labelKey: 'mcp.adminAudit.preset24h' },
  { value: '7d', labelKey: 'mcp.adminAudit.preset7d' },
  { value: '30d', labelKey: 'mcp.adminAudit.preset30d' },
];

const PERIOD_HOURS: Record<Exclude<Period, 'today'>, number> = { '24h': 24, '7d': 24 * 7, '30d': 24 * 30 };

export function rangeForPeriod(period: Period, now = new Date()): DateRange {
  if (period === 'today') {
    return { from: startOfDay(now), to: now };
  }
  return { from: new Date(now.getTime() - PERIOD_HOURS[period] * 3600_000), to: now };
}

function startOfDay(date: Date): Date {
  return new Date(date.getFullYear(), date.getMonth(), date.getDate());
}
