import { BadgeKind } from '../../../ui/badge/badge.component';
import { IntegrationStatus } from './integrations.model';

export interface IntegrationBadge {
  kind: BadgeKind;
  key: string;
}

/** Бейдж каталога: «работает» только при живом health, а не по одному включённому переключателю. */
export function integrationBadge(integration: IntegrationStatus): IntegrationBadge {
  if (integration.missingSecrets.length || integration.health.status === 'NOT_CONFIGURED') {
    return { kind: 'warn', key: 'mcp.integrations.serviceStatusNeedsKey' };
  }
  if (!integration.enabled) {
    return { kind: 'neutral', key: 'mcp.integrations.serviceStatusDisabled' };
  }
  switch (integration.health.status) {
    case 'DOWN':
      return { kind: 'danger', key: 'mcp.integrations.serviceStatusDown' };
    case 'DEGRADED':
      return { kind: 'warn', key: 'mcp.integrations.serviceStatusDegraded' };
    default:
      return { kind: 'ok', key: 'mcp.integrations.serviceStatusWorking' };
  }
}
