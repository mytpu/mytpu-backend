import { BadgeKind } from '../../../ui/badge/badge.component';

type Translate = (key: string, params?: Record<string, string | number>) => string;

export function tagLabel(kind: string, t: Translate): string {
  switch (kind) {
    case 'site': return t('rag.sources.tagSite');
    case 'base':
    case 'dataset': return t('rag.sources.tagBase');
    default: return t('rag.sources.tagConsole');
  }
}

export function formatShortDate(iso?: string): string {
  if (!iso) return '—';
  return new Date(iso).toLocaleDateString('ru-RU', { day: '2-digit', month: '2-digit' });
}

export function jobBadgeKind(status: string): BadgeKind {
  switch (status) {
    case 'done': return 'ok';
    case 'running': return 'info';
    case 'failed': return 'danger';
    default: return 'neutral';
  }
}

export function jobStatusLabel(status: string, t: Translate): string {
  switch (status) {
    case 'done': return t('rag.sources.jobStatusDone');
    case 'running': return t('rag.sources.jobStatusRunning');
    case 'failed': return t('rag.sources.jobStatusFailed');
    case 'queued': return t('rag.sources.jobStatusQueued');
    default: return status;
  }
}

export function stageActive(status: string, idx: number): boolean {
  if (status === 'done') return true;
  if (status === 'failed') return idx === 1;
  if (status === 'running') return idx <= 3;
  if (status === 'queued') return idx <= 1;
  return false;
}
