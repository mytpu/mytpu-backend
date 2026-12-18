import { Component, computed, input, output, signal } from '@angular/core';
import { IntegrationStatus, IntegrationView, ToolView } from './integrations.model';
import { IntegrationRowComponent } from './integration-row.component';
import { ToolRowComponent } from './tool-row.component';
import { IntegrationGroup, groupIntegrations, integrationGroupView } from './integrations.view';

@Component({
  selector: 'app-integrations-tree',
  standalone: true,
  imports: [IntegrationRowComponent, ToolRowComponent],
  template: `
    <div class="tree-root">
      @for (group of groups(); track group.key) {
        <div class="integration-node">
          <app-integration-row
            [integration]="group.integration"
            [expanded]="isExpanded(group)"
            [selected]="isSelected(group)"
            [canChange]="canChange()"
            [hasTools]="group.tools.length > 0"
            [busy]="isBusy(group)"
            [outputFields]="group.outputFields"
            (toggleExpand)="toggleExpand(group)"
            (select)="integrationSelect.emit(groupView(group))"
            (toggle)="onIntegToggle(group, $event)"
          />

          @if (isExpanded(group)) {
            <div class="tools-list" animate.enter="m-reveal-enter" animate.leave="m-reveal-leave">
              @for (entry of group.tools; track entry.tool.name) {
                <app-tool-row
                  [tool]="entry.tool"
                  [selected]="selectedTool()?.name === entry.tool.name"
                  [parentEnabled]="entry.integration.enabled"
                  [canChange]="canChange()"
                  [busy]="busyTools().has(entry.tool.name)"
                  (select)="toolSelect.emit({ tool: entry.tool, integration: entry.integration })"
                  (toggle)="onToolToggle(entry.tool, $event)"
                />
              }
            </div>
          }
        </div>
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
  readonly integToggle = output<{
    integration: IntegrationStatus;
    integrations: IntegrationStatus[];
    enabled: boolean;
  }>();
  readonly toolToggle = output<{ tool: ToolView; enabled: boolean }>();

  readonly expandedIds = signal<Set<string>>(
    new Set(['api.tpu.ru', 'lk', 'rasp', 'lms', 'help', 'devdocs', 'site', 'mail']),
  );

  /** API авторизации, расписание и учебные данные — один блок «API авторизации ТПУ». */
  readonly groups = computed<IntegrationGroup[]>(() => groupIntegrations(this.items()));

  isExpanded(group: IntegrationGroup): boolean {
    return group.tools.length > 0 && this.expandedIds().has(group.key);
  }

  toggleExpand(group: IntegrationGroup): void {
    if (group.tools.length === 0) return;
    const s = new Set(this.expandedIds());
    if (s.has(group.key)) s.delete(group.key);
    else s.add(group.key);
    this.expandedIds.set(s);
  }

  isSelected(group: IntegrationGroup): boolean {
    const id = this.selectedIntegrationId();
    return id !== null && group.items.some((item) => item.integration.id === id);
  }

  isBusy(group: IntegrationGroup): boolean {
    return group.items.some((item) => this.busyIntegrations().has(item.integration.id));
  }

  groupView(group: IntegrationGroup): IntegrationView {
    return integrationGroupView(group);
  }

  onIntegToggle(group: IntegrationGroup, enabled: boolean): void {
    this.integToggle.emit({
      integration: group.integration,
      integrations: group.items.map((item) => item.integration),
      enabled,
    });
  }

  onToolToggle(tool: ToolView, enabled: boolean): void {
    this.toolToggle.emit({ tool, enabled });
  }
}
