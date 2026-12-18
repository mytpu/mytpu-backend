import { Component, computed, input, output, signal } from '@angular/core';
import { TPipe } from '../../../core/i18n/t.pipe';
import { FieldView, IntegrationView, ToolView } from './integrations.model';
import { IntegrationRowComponent } from './integration-row.component';
import { ToolRowComponent } from './tool-row.component';

@Component({
  selector: 'app-integrations-tree',
  standalone: true,
  imports: [TPipe, IntegrationRowComponent, ToolRowComponent],
  template: `
    <div class="tree-root">
      @for (group of groups(); track group.id) {
        @if (group.apiDomain) {
          <div class="api-head">
            <span class="api-domain">{{ group.apiDomain }}</span>
            @if (group.fields.length) {
              <div class="fields-row">
                <span class="fields-label">{{ 'mcp.integrations.fieldsLabel' | t }}</span>
                @for (field of group.fields; track field.name + '|' + field.sensitivity) {
                  <span [class]="'field-chip sens-' + field.sensitivity">
                    <span class="field-name">{{ field.name }}</span>
                    <span class="field-sens">{{ ('mcp.integrations.sensitivity.' + field.sensitivity) | t }}</span>
                  </span>
                }
              </div>
            }
          </div>
        }
        @for (item of group.items; track item.integration.id) {
          <div class="integration-node">
            <app-integration-row
              [integration]="item.integration"
              [expanded]="isExpanded(item)"
              [selected]="selectedIntegrationId() === item.integration.id"
              [canChange]="canChange()"
              [hasTools]="item.tools.length > 0"
              [busy]="busyIntegrations().has(item.integration.id)"
              [outputFields]="item.outputFields ?? []"
              [hideFields]="!!group.apiDomain"
              [hideDomain]="!!group.apiDomain"
              (toggleExpand)="toggleExpand(item)"
              (select)="integrationSelect.emit(item)"
              (toggle)="onIntegToggle(item, $event)"
            />

            @if (isExpanded(item)) {
              <div class="tools-list" animate.enter="m-reveal-enter" animate.leave="m-reveal-leave">
                @for (tool of item.tools; track tool.name) {
                  <app-tool-row
                    [tool]="tool"
                    [selected]="selectedTool()?.name === tool.name"
                    [parentEnabled]="item.integration.enabled"
                    [canChange]="canChange()"
                    [busy]="busyTools().has(tool.name)"
                    (select)="toolSelect.emit({ tool, integration: item.integration })"
                    (toggle)="onToolToggle(tool, $event)"
                  />
                }
              </div>
            }
          </div>
        }
      }
    </div>
  `,
  styles: `
    :host {
      display: block;
      width: 100%;
    }
    .tree-root {
      display: flex;
      flex-direction: column;
      gap: var(--space-2);
    }
    .integration-node {
      border-bottom: 1px solid var(--line);
      padding-bottom: var(--space-2);
    }
    .integration-node:last-child {
      border-bottom: none;
      padding-bottom: 0;
    }
    .tools-list {
      display: flex;
      flex-direction: column;
      gap: 4px;
      margin-top: 4px;
      margin-left: 48px;
    }
    .api-head {
      display: flex;
      flex-direction: column;
      gap: 4px;
      padding: 2px 8px 0;
    }
    .api-domain {
      font-family: var(--font-mono);
      font-size: 12px;
      font-weight: 700;
      color: var(--text-secondary);
    }
    .fields-row {
      display: flex;
      align-items: center;
      flex-wrap: wrap;
      gap: 4px 6px;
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
export class IntegrationsTreeComponent {
  readonly items = input.required<IntegrationView[]>();
  readonly selectedTool = input<ToolView | null>(null);
  readonly selectedIntegrationId = input<string | null>(null);
  readonly canChange = input<boolean>(true);
  readonly busyIntegrations = input<ReadonlySet<string>>(new Set<string>());
  readonly busyTools = input<ReadonlySet<string>>(new Set<string>());

  readonly toolSelect = output<{ tool: ToolView; integration: IntegrationView['integration'] }>();
  readonly integrationSelect = output<IntegrationView>();
  readonly integToggle = output<{ integration: IntegrationView['integration']; enabled: boolean }>();
  readonly toolToggle = output<{ tool: ToolView; enabled: boolean }>();

  readonly expandedIds = signal<Set<string>>(new Set(['lk', 'rasp', 'lms', 'help', 'devdocs', 'site', 'mail']));

  /** Интеграции одного API показываем под одной шапкой: поля собираются из всех инструментов. */
  readonly groups = computed<ApiGroup[]>(() => {
    const groups = new Map<string, ApiGroup>();
    for (const item of this.items()) {
      const id = item.integration.id;
      const apiDomain = TPU_API_IDS.has(id) ? 'api.tpu.ru' : '';
      const groupId = apiDomain || id;
      let group = groups.get(groupId);
      if (!group) {
        group = { id: groupId, apiDomain, items: [], fields: [] };
        groups.set(groupId, group);
      }
      group.items.push(item);
      for (const field of fieldsOf(item)) {
        if (!group.fields.some((known) => known.name === field.name && known.sensitivity === field.sensitivity)) {
          group.fields.push(field);
        }
      }
    }
    return [...groups.values()];
  });

  isExpanded(item: IntegrationView): boolean {
    return item.tools.length > 0 && this.expandedIds().has(item.integration.id);
  }

  toggleExpand(item: IntegrationView): void {
    if (item.tools.length === 0) return;
    const id = item.integration.id;
    const s = new Set(this.expandedIds());
    if (s.has(id)) s.delete(id);
    else s.add(id);
    this.expandedIds.set(s);
  }

  onIntegToggle(item: IntegrationView, enabled: boolean): void {
    this.integToggle.emit({ integration: item.integration, enabled });
  }

  onToolToggle(tool: ToolView, enabled: boolean): void {
    this.toolToggle.emit({ tool, enabled });
  }
}

const TPU_API_IDS = new Set(['academic', 'auth', 'rasp']);

interface ApiGroup {
  id: string;
  apiDomain: string;
  items: IntegrationView[];
  fields: FieldView[];
}

function fieldsOf(item: IntegrationView): FieldView[] {
  return [
    ...(item.outputFields ?? []),
    ...item.tools.flatMap((tool) => tool.outputFields ?? []),
  ];
}
