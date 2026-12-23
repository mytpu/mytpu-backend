import { Injectable, signal } from '@angular/core';

export type Theme = 'light' | 'dark';

const STORAGE_KEY = 'mytpu.console.theme';
const DARK_MEDIA = '(prefers-color-scheme: dark)';

@Injectable({
  providedIn: 'root',
})
export class ThemeService {
  private readonly savedTheme = this.readSavedTheme();
  private manualChoice = this.savedTheme !== null;
  private readonly darkQuery = typeof matchMedia !== 'undefined' ? matchMedia(DARK_MEDIA) : null;

  readonly theme = signal<Theme>(this.savedTheme ?? this.systemTheme());

  constructor() {
    this.applyTheme(this.theme());
    this.darkQuery?.addEventListener('change', this.onSystemThemeChange);
  }

  toggleTheme(): void {
    const next: Theme = this.theme() === 'light' ? 'dark' : 'light';
    this.setTheme(next);
  }

  setTheme(theme: Theme): void {
    this.manualChoice = true;
    this.theme.set(theme);
    this.applyAnimated(theme);
    try {
      if (typeof localStorage !== 'undefined') {
        localStorage.setItem(STORAGE_KEY, theme);
      }
    } catch {
      // localStorage may fail in private/sandbox mode
    }
  }

  /** Системная тема меняется на лету, пока пользователь не выбрал свою. */
  private readonly onSystemThemeChange = (event: MediaQueryListEvent): void => {
    if (this.manualChoice) {
      return;
    }
    const next: Theme = event.matches ? 'dark' : 'light';
    if (next === this.theme()) {
      return;
    }
    this.theme.set(next);
    this.applyAnimated(next);
  };

  /**
   * Смена темы с плавным переходом кадра. Без поддержки View Transitions, при «меньше движения» и в фоновой вкладке
   * (там переход обрывается InvalidStateError) — сразу, без анимации.
   */
  private applyAnimated(theme: Theme): void {
    const doc = typeof document !== 'undefined' ? (document as Document & { startViewTransition?: (cb: () => void) => unknown }) : null;
    const reduced = typeof matchMedia !== 'undefined' && matchMedia('(prefers-reduced-motion: reduce)').matches;
    if (!doc?.startViewTransition || reduced || doc.visibilityState !== 'visible') {
      this.applyTheme(theme);
      return;
    }
    try {
      doc.startViewTransition(() => this.applyTheme(theme));
    } catch {
      this.applyTheme(theme);
    }
  }

  private applyTheme(theme: Theme): void {
    if (typeof document !== 'undefined') {
      document.documentElement.dataset['theme'] = theme;
    }
  }

  private systemTheme(): Theme {
    return this.darkQuery?.matches ? 'dark' : 'light';
  }

  private readSavedTheme(): Theme | null {
    try {
      if (typeof localStorage !== 'undefined') {
        const stored = localStorage.getItem(STORAGE_KEY);
        if (stored === 'light' || stored === 'dark') {
          return stored;
        }
      }
    } catch {
      // Ignore localStorage read errors
    }
    return null;
  }
}
