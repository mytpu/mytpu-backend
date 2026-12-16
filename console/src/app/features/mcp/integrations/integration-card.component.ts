import { Component, computed, input } from '@angular/core';
import { TPipe } from '../../../core/i18n/t.pipe';
import { BadgeComponent, BadgeKind } from '../../../ui/badge/badge.component';
import { CardComponent } from '../../../ui/card/card.component';
import { IntegrationView } from './integrations.model';

/** Сводка выбранной интеграции: состояние, разрешения и поля ответа. */
@Component({
  selector: 'app-integration-card',
  standalone: true,
  imports: [TPipe, BadgeComponent, CardComponent],
  template: `
    <app-card [label]="view().integration.title" icon="plug">
      <div class="panel">
        <div class="status-row">
          <app-badge [kind]="statusKind()">{{ statusKey() | t }}</app-badge>
          <span class="tools-count">{{ 'mcp.integrations.toolsCount' | t: { count: view().tools.length } }}</span>
        </div>

        @if (view().integration.scopes.length) {
          <div class="section">
            <span class="section-title">{{ 'mcp.integrations.scopesTitle' | t }}</span>
            @for (scope of view().integration.scopes; track scope.name) {
              <div class="scope-row">
                <div class="scope-head">
                  <span class="scope-title">{{ scope.title }}</span>
                  <code class="scope-code">{{ scope.name }}</code>
                </div>
                @if (scope.description) {
                  <span class="scope-desc">{{ scope.description }}</span>
                }
              </div>
            }
          </div>
        }

        @if (view().outputFields?.length) {
          <div class="section">
            <span class="section-title">{{ 'mcp.integrations.fieldsLabel' | t }}</span>
            <div class="fields-row">
              @for (field of view().outputFields; track field.name) {
                <span [class]="'field-chip sens-' + field.sensitivity">
                  <span class="field-name">{{ field.name }}</span>
                  <span class="field-sens">{{ sensitivityKey(field.sensitivity) | t }}</span>
                </span>
              }
            </div>
          </div>
        }

        <p class="hint">
          {{ (view().tools.length ? 'mcp.integrations.integrationSelectTool' : 'mcp.integrations.integrationNoTools') | t }}
        </p>
      </div>
    </app-card>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }
    .panel {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .status-row {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-2);
    }
    .tools-count {
      font-size: 12px;
      color: var(--text-muted);
    }
    .section {
      display: flex;
      flex-direction: column;
      gap: 6px;
    }
    .section-title {
      font-size: 12px;
      font-weight: 700;
      color: var(--text-secondary);
    }
    .scope-row {
      display: flex;
      flex-direction: column;
      gap: 2px;
      padding: 8px 10px;
      border-radius: var(--radius-button);
      background: var(--bg-nested);
    }
    .scope-head {
      display: flex;
      align-items: center;
      justify-content: space-between;
      gap: var(--space-2);
    }
    .scope-title {
      font-size: 13px;
      font-weight: 600;
      color: var(--text-primary);
    }
    .scope-code {
      font-family: var(--font-mono);
      font-size: 11px;
      color: var(--text-muted);
      overflow-wrap: anywhere;
    }
    .scope-desc {
      font-size: 12px;
      color: var(--text-secondary);
    }
    .fields-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 4px 6px;
    }
    .field-chip {
      display: inline-flex;
      align-items: baseline;
      gap: 4px;
      padding: 1px 8px;
      border: 1px solid var(--border-tile);
      border-radius: var(--radius-pill);
      background: var(--bg-tile);
      line-height: 1.4;
    }
    .field-name {
      font-family: var(--font-mono);
      font-size: 11px;
      font-weight: 600;
      color: var(--text-primary);
    }
    .field-sens {
      font-size: 10px;
      color: var(--text-secondary);
    }
    .field-chip.sens-personal {
      border-color: var(--warn-icon);
    }
    .field-chip.sens-personal .field-sens {
      color: var(--warn-text);
    }
    .field-chip.sens-sensitive {
      border-color: var(--danger-text);
    }
    .field-chip.sens-sensitive .field-sens {
      color: var(--danger-text);
    }
    .hint {
      margin: 0;
      font-size: 13px;
      line-height: 1.45;
      color: var(--text-secondary);
    }
  `,
})
export class IntegrationCardComponent {
  readonly view = input.required<IntegrationView>();

  readonly statusKind = computed<BadgeKind>(() => {
    const integration = this.view().integration;
    if (integration.missingSecrets.length) return 'warn';
    return integration.enabled ? 'ok' : 'neutral';
  });

  readonly statusKey = computed(() => {
    const integration = this.view().integration;
    if (integration.missingSecrets.length) return 'mcp.integrations.serviceStatusNeedsKey';
    return integration.enabled ? 'mcp.integrations.serviceStatusWorking' : 'mcp.integrations.serviceStatusDisabled';
  });

  sensitivityKey(sensitivity: string): string {
    return `mcp.integrations.sensitivity.${sensitivity}`;
  }
}
