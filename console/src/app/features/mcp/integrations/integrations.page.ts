import { Component, inject, OnInit } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TPipe } from '../../../core/i18n/t.pipe';
import { CardComponent } from '../../../ui/card/card.component';
import { EmptyStateComponent } from '../../../ui/empty-state/empty-state.component';
import { IconComponent } from '../../../ui/icon/icon.component';
import { SkeletonComponent } from '../../../ui/skeleton/skeleton.component';
import { IntegrationsTreeComponent } from './integrations-tree.component';
import { ToolLimitsCardComponent } from './tool-limits-card.component';
import { IntegrationCardComponent } from './integration-card.component';
import { DisableConfirmDialogComponent } from './disable-confirm-dialog.component';
import { CountdownToastComponent } from './countdown-toast.component';
import { IntegrationsStore } from './integrations.store';

@Component({
  selector: 'app-integrations-page',
  standalone: true,
  imports: [
    FormsModule, TPipe, CardComponent, EmptyStateComponent, IconComponent, SkeletonComponent,
    IntegrationsTreeComponent, ToolLimitsCardComponent, IntegrationCardComponent,
    DisableConfirmDialogComponent, CountdownToastComponent,
  ],
  providers: [IntegrationsStore],
  templateUrl: './integrations.page.html',
  styleUrl: './integrations.page.css',
})
export class IntegrationsPage implements OnInit {
  readonly store = inject(IntegrationsStore);

  readonly loading = this.store.loading;
  readonly error = this.store.error;
  readonly searchQuery = this.store.searchQuery;
  readonly selectedTool = this.store.selectedTool;
  readonly selectedIntegration = this.store.selectedIntegration;
  readonly selectedIntegrationDetails = this.store.selectedIntegrationDetails;
  readonly savingLimits = this.store.savingLimits;
  readonly busyIntegrations = this.store.busyIntegrations;
  readonly busyTools = this.store.busyTools;
  readonly toggleError = this.store.toggleError;
  readonly pendingDisable = this.store.pendingDisable;
  readonly submittingDisable = this.store.submittingDisable;
  readonly disabledToastItem = this.store.disabledToastItem;
  readonly canChange = this.store.canChange;
  readonly filteredItems = this.store.filteredItems;

  ngOnInit(): void {
    this.store.loadCatalog();
  }
}
