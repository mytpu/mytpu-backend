import { Component, input, OnInit, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { TPipe } from '../../../core/i18n/t.pipe';
import { ButtonComponent } from '../../../ui/button/button.component';
import { DialogComponent } from '../../../ui/dialog/dialog.component';

@Component({
  selector: 'app-extend-dialog',
  standalone: true,
  imports: [FormsModule, TPipe, ButtonComponent, DialogComponent],
  template: `
    <div class="overlay">
      <app-dialog
        [title]="'mcp.keys.extendDialogTitle' | t"
        [subtitle]="'mcp.keys.extendDialogSubtitle' | t"
        (closed)="cancel.emit()"
      >
        <div class="field-row">
          <label class="label">{{ 'mcp.keys.extendDaysLabel' | t }}</label>
          <input
            type="number"
            min="1"
            [max]="maxDays()"
            class="num-input"
            [ngModel]="days()"
            (ngModelChange)="onDaysChange($event)"
          />
          <span class="hint">{{ 'mcp.keys.extendDaysHint' | t: { max: maxDays() } }}</span>
        </div>

        <div actions class="actions-row">
          <app-button kind="ghost" (btnClick)="cancel.emit()">
            {{ 'actions.cancel' | t }}
          </app-button>
          <app-button kind="primary" [disabled]="submitting()" (btnClick)="onSubmit()">
            {{ 'mcp.keys.extendSubmit' | t }}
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
    .field-row {
      display: flex;
      flex-direction: column;
      gap: 6px;
    }
    .label {
      font-size: 13px;
      font-weight: 600;
      color: var(--text-secondary);
    }
    .hint {
      font-size: 12px;
      color: var(--text-muted);
    }
    .num-input {
      height: var(--height-field);
      border: 1px solid var(--border-tile);
      border-radius: var(--radius-button);
      background: var(--bg-tile);
      color: var(--text-primary);
      padding: 0 var(--space-3);
      font-family: var(--font-sans);
      font-size: 14px;
      outline: none;
      transition: border-color var(--dur-fast) var(--ease);
    }
    .num-input:focus {
      border-color: var(--green-action);
    }
    .actions-row {
      display: flex;
      justify-content: flex-end;
      gap: var(--space-2);
      width: 100%;
    }
  `,
})
export class ExtendDialogComponent implements OnInit {
  readonly submitting = input<boolean>(false);
  readonly maxDays = input<number>(365);

  readonly days = signal<number>(365);
  readonly submitExtend = output<number>();
  readonly cancel = output<void>();

  ngOnInit(): void {
    this.days.set(Math.max(1, this.maxDays()));
  }

  onDaysChange(value: number): void {
    const next = Number(value) || 1;
    this.days.set(Math.max(1, Math.min(this.maxDays(), next)));
  }

  onSubmit(): void {
    this.submitExtend.emit(this.days());
  }
}
