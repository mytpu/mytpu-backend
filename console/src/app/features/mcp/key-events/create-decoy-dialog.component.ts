import { Component, input, output, signal } from '@angular/core';
import { TPipe } from '../../../core/i18n/t.pipe';
import { ButtonComponent } from '../../../ui/button/button.component';
import { DialogComponent } from '../../../ui/dialog/dialog.component';

@Component({
  selector: 'app-create-decoy-dialog',
  standalone: true,
  imports: [TPipe, ButtonComponent, DialogComponent],
  template: `
    <div class="overlay">
      <app-dialog
        [title]="'mcp.events.dialogCreateDecoyTitle' | t"
        [subtitle]="'mcp.events.dialogCreateDecoySubtitle' | t"
        (closed)="cancel.emit()"
      >
        <div class="dialog-body">
          <div class="field-col">
            <label class="label" for="decoy-owner">{{ 'mcp.events.dialogCreateDecoyLabel' | t }}</label>
            <input
              id="decoy-owner"
              class="text-input"
              type="text"
              maxlength="200"
              [placeholder]="'mcp.events.dialogCreateDecoyPlaceholder' | t"
              [value]="owner()"
              (input)="owner.set($any($event.target).value)"
            />
          </div>
          <p class="note">{{ 'mcp.events.dialogCreateDecoyNote' | t }}</p>
        </div>

        <div actions class="actions-row">
          <app-button kind="ghost" (btnClick)="cancel.emit()">
            {{ 'actions.cancel' | t }}
          </app-button>
          <app-button
            kind="primary"
            [disabled]="submitting() || !owner().trim()"
            (btnClick)="onSubmit()"
          >
            {{ 'mcp.events.dialogCreateDecoySubmit' | t }}
          </app-button>
        </div>
      </app-dialog>
    </div>
  `,
  styles: `
    :host {
      display: block;
    }
    .overlay {
      position: fixed;
      inset: 0;
      background: var(--bg-overlay);
      display: flex;
      align-items: center;
      justify-content: center;
      z-index: 999;
      padding: var(--space-4);
      box-sizing: border-box;
    }
    .dialog-body {
      display: flex;
      flex-direction: column;
      gap: var(--space-3);
    }
    .field-col {
      display: flex;
      flex-direction: column;
      gap: 6px;
    }
    .label {
      font-size: 13px;
      font-weight: 600;
      color: var(--text-secondary);
    }
    .text-input {
      border: 1px solid var(--border-tile);
      border-radius: var(--radius-button);
      background: var(--bg-nested);
      color: var(--text-primary);
      padding: 8px 12px;
      font: inherit;
      font-size: 14px;
      outline: none;
    }
    .text-input:focus {
      border-color: var(--green-action);
    }
    .note {
      margin: 0;
      font-size: 12px;
      line-height: 1.45;
      color: var(--text-secondary);
    }
    .actions-row {
      display: flex;
      justify-content: flex-end;
      gap: var(--space-2);
      width: 100%;
    }
  `,
})
export class CreateDecoyDialogComponent {
  readonly submitting = input<boolean>(false);

  readonly owner = signal<string>('');
  readonly create = output<string>();
  readonly cancel = output<void>();

  onSubmit(): void {
    const value = this.owner().trim();
    if (value) this.create.emit(value);
  }
}
