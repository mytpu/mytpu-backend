import { Component, input, output, signal } from '@angular/core';
import { IntegrationView, ToolView } from './integrations.model';
import { IntegrationRowComponent } from './integration-row.component';
import { ToolRowComponent } from './tool-row.component';

@Component({
  selector: 'app-integrations-tree',
  standalone: true,
  imports: [IntegrationRowComponent, ToolRowComponent],
  template: `
    <div class="tree-root">
      @for (item of items(); track item.integration.id) {
        <div class="integration-node">
          <app-integration-row
            [integration]="item.integration"
            [expanded]="isExpanded(item)"
            [selected]="selectedIntegrationId() === item.integration.id"
            [canChange]="canChange()"
            [hasTools]="item.tools.length > 0"
            [busy]="busyIntegrations().has(item.integration.id)"
            [outputFields]="item.outputFields ?? []"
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
  readonly integToggle = output<{ integration: IntegrationView['integration']; enabled: boolean }>();
  readonly toolToggle = output<{ tool: ToolView; enabled: boolean }>();

  readonly expandedIds = signal<Set<string>>(new Set(['lk', 'rasp', 'lms', 'help', 'devdocs', 'site', 'mail']));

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
