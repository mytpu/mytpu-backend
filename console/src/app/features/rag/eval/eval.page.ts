import { Component, signal } from '@angular/core';
import { TPipe } from '../../../core/i18n/t.pipe';
import { EvalAssistantTabComponent } from './eval-assistant-tab.component';
import { EvalRagTabComponent } from './eval-rag-tab.component';

type EvalTab = 'rag' | 'assistant';

@Component({
  selector: 'app-eval-page',
  standalone: true,
  imports: [TPipe, EvalRagTabComponent, EvalAssistantTabComponent],
  templateUrl: './eval.page.html',
  styleUrl: './eval.page.css',
})
export class EvalPage {
  readonly tab = signal<EvalTab>('rag');

  select(tab: EvalTab): void {
    this.tab.set(tab);
  }

  onTabKey(event: KeyboardEvent, current: EvalTab): void {
    if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') return;
    event.preventDefault();
    const next: EvalTab = current === 'rag' ? 'assistant' : 'rag';
    this.tab.set(next);
    const id = next === 'rag' ? 'eval-tab-rag' : 'eval-tab-assistant';
    queueMicrotask(() => document.getElementById(id)?.focus());
  }
}
