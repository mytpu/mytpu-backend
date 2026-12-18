import { Component, inject, input, output } from '@angular/core';
import { I18n } from '../../../core/i18n/i18n.service';
import { TPipe } from '../../../core/i18n/t.pipe';
import { BadgeComponent } from '../../../ui/badge/badge.component';
import { IconComponent, IconName } from '../../../ui/icon/icon.component';
import { serviceAppearance, serviceToneClass } from '../../../ui/service-appearance';
import { ToggleComponent } from '../../../ui/toggle/toggle.component';
import { FieldView, IntegrationStatus } from './integrations.model';

@Component({
  selector: 'app-integration-row',
  standalone: true,
  imports: [TPipe, BadgeComponent, IconComponent, ToggleComponent],
  template: `
    <div class="integration-row" [class.is-selected]="selected()" [attr.aria-busy]="busy()" (click)="select.emit()">
      @if (hasTools()) {
        <button
          type="button"
          class="expand-btn"
          [attr.aria-expanded]="expanded()"
          [attr.aria-label]="(expanded() ? 'mcp.integrations.collapseTools' : 'mcp.integrations.expandTools') | t"
          (click)="$event.stopPropagation(); toggleExpand.emit()"
        >
          <app-icon [name]="expanded() ? 'chevDown' : 'chevRight'" [size]="16" />
        </button>
      } @else {
        <span class="expand-spacer" aria-hidden="true"></span>
      }
      <div [class]="'source-sq ' + getSourceClass(integration().id)">
        <app-icon [name]="getSourceIcon(integration().id)" [size]="18" />
      </div>
      <div class="title-col">
        <span class="integ-title">{{ integration().title }}</span>
        @if (!hideDomain()) {
          <span class="integ-sub">{{ getDomain(integration().id) }}</span>
        }
        @if (!hideFields() && outputFields().length) {
          <div class="fields-row">
            <span class="fields-label">{{ 'mcp.integrations.fieldsLabel' | t }}</span>
            @for (field of outputFields(); track field.name) {
              <span [class]="'field-chip sens-' + field.sensitivity">
                <span class="field-name">{{ field.name }}</span>
                <span class="field-sens">{{ sensitivityKey(field.sensitivity) | t }}</span>
              </span>
            }
          </div>
        }
      </div>
      <div class="chips-col">
        @if (busy()) {
          <app-badge kind="info">{{ busyLabel() | t }}</app-badge>
        } @else if (integration().missingSecrets.length) {
          <app-badge kind="warn">{{ 'mcp.integrations.serviceStatusNeedsKey' | t }}</app-badge>
        } @else if (integration().enabled) {
          <app-badge kind="ok">{{ 'mcp.integrations.serviceStatusWorking' | t }}</app-badge>
        } @else {
          <app-badge kind="neutral">{{ 'mcp.integrations.serviceStatusDisabled' | t }}</app-badge>
        }
      </div>
      <div class="toggle-wrap" (click)="$event.stopPropagation()">
        <app-toggle
          [checked]="integration().enabled"
          [disabled]="!canChange() || busy()"
          (changed)="toggle.emit($event)"
        />
      </div>
    </div>
  `,
  styles: `
    :host {
      display: block;
    }
    .integration-row {
      display: flex;
      align-items: center;
      gap: var(--space-3);
      padding: 10px 8px;
      border-radius: var(--radius-card);
      cursor: pointer;
      position: relative;
      isolation: isolate;
    }
    .integration-row:hover {
      background: var(--bg-nested);
    }
    .integration-row.is-selected {
      background: transparent;
    }
    .integration-row.is-selected::before {
      content: '';
      position: absolute;
      inset: 3px 6px;
      border: 1px solid var(--green-icon);
      border-radius: 6px;
      background: var(--green-soft);
      z-index: -1;
    }
    .expand-btn {
      background: transparent;
      border: none;
      width: 32px;
      height: 32px;
      padding: 8px;
      color: var(--text-muted);
      cursor: pointer;
      display: flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
      border-radius: 8px;
    }
    .expand-btn:hover {
      background: var(--bg-nested);
    }
    .expand-spacer {
      width: 32px;
      height: 32px;
      flex-shrink: 0;
    }
    .source-sq {
      width: 36px;
      height: 36px;
      border-radius: 10px;
      display: flex;
      align-items: center;
      justify-content: center;
      flex-shrink: 0;
    }
    .source-sq.tone-blue { background: var(--source-blue-soft); color: var(--source-blue); }
    .source-sq.tone-green { background: var(--source-green-soft); color: var(--source-green); }
    .source-sq.tone-orange { background: var(--source-orange-soft); color: var(--source-orange); }
    .source-sq.tone-violet { background: var(--source-violet-soft); color: var(--source-violet); }
    .source-sq.tone-grey { background: var(--source-grey-soft); color: var(--source-grey); }
    .title-col {
      display: flex;
      flex-direction: column;
      flex: 1;
      gap: 2px;
    }
    .integ-title {
      font-size: 15px;
      font-weight: 700;
      color: var(--text-primary);
    }
    .integ-sub {
      font-size: 12px;
      color: var(--text-secondary);
    }
    .chips-col {
      display: flex;
      align-items: center;
      gap: var(--space-2);
    }
    .fields-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 4px 6px;
      margin-top: 2px;
    }
    .fields-label {
      font-size: 11px;
      color: var(--text-secondary);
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
  `,
})
export class IntegrationRowComponent {
  private readonly i18n = inject(I18n);
  readonly integration = input.required<IntegrationStatus>();
  readonly expanded = input<boolean>(false);
  readonly selected = input<boolean>(false);
  readonly canChange = input<boolean>(true);
  readonly hasTools = input<boolean>(true);
  readonly busy = input<boolean>(false);
  readonly outputFields = input<FieldView[]>([]);
  readonly hideFields = input<boolean>(false);
  readonly hideDomain = input<boolean>(false);

  readonly toggleExpand = output<void>();
  readonly toggle = output<boolean>();
  readonly select = output<void>();

  busyLabel(): string {
    return this.integration().enabled ? 'mcp.integrations.disabling' : 'mcp.integrations.enabling';
  }

  sensitivityKey(sensitivity: string): string {
    return `mcp.integrations.sensitivity.${sensitivity}`;
  }

  getSourceIcon(id: string): IconName {
    return serviceAppearance(id).icon;
  }

  getSourceClass(id: string): string {
    return serviceToneClass(id);
  }

  getDomain(id: string): string {
    switch (id) {
      case 'lk': return 'lk.tpu.ru';
      case 'rasp': return 'api.tpu.ru';
      case 'lms': return 'lms.tpu.ru';
      case 'help': return 'help.tpu.ru';
      case 'devdocs': return this.i18n.t('mcp.integrations.hostDevdocs');
      case 'site': return this.i18n.t('mcp.integrations.hostSite');
      case 'mail': return 'mail.tpu.ru';
      case 'auth': return 'api.tpu.ru';
      case 'docs': return this.i18n.t('mcp.integrations.hostDocs');
      case 'academic': return 'api.tpu.ru';
      default: return '';
    }
  }
}
