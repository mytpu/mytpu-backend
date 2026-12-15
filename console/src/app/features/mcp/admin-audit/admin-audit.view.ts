import { BadgeKind } from '../../../ui/badge/badge.component';
import { AdminRow } from './admin-audit.model';
import { AuditSummary, actionKind, actionLabel, objectLabel, summarize } from './admin-audit.describe';
import { AuditDetails, details } from './admin-audit.fields';

type Translate = (key: string, params?: Record<string, string | number>) => string;

/** Строка журнала, подготовленная для показа: итог и подписи считаются один раз при загрузке. */
export interface AuditView {
  row: AdminRow;
  date: string;
  time: string;
  action: string;
  kind: BadgeKind;
  object: string;
  summary: AuditSummary;
  details: AuditDetails;
}

export function auditView(row: AdminRow, t: Translate): AuditView {
  const date = new Date(row.at);
  const summary = summarize(row, t);
  return {
    row,
    date: `${two(date.getDate())}.${two(date.getMonth() + 1)}`,
    time: `${two(date.getHours())}:${two(date.getMinutes())}:${two(date.getSeconds())}`,
    action: actionLabel(row.action, t),
    kind: actionKind(row, summary.failed),
    object: objectLabel(row, t),
    summary,
    details: details(row),
  };
}

function two(value: number): string {
  return String(value).padStart(2, '0');
}
