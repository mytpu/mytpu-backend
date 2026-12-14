import { IconName } from './icon/icon.component';

export type ServiceTone = 'blue' | 'green' | 'orange' | 'violet' | 'grey';

export interface ServiceAppearance {
  icon: IconName;
  tone: ServiceTone;
}

/**
 * Иконка и цвет сервиса — одна карта для «Интеграций» и «Мастера ключей».
 * Id приходят из каталога шлюза; неизвестный id получает нейтральную плашку, а не пустую.
 */
export function serviceAppearance(id: string): ServiceAppearance {
  switch (id) {
    case 'auth': return { icon: 'shield', tone: 'blue' };
    case 'lk': return { icon: 'user', tone: 'blue' };
    case 'rasp': return { icon: 'calendar', tone: 'green' };
    case 'lms': return { icon: 'cap', tone: 'orange' };
    case 'help': return { icon: 'wrench', tone: 'violet' };
    case 'docs':
    case 'devdocs': return { icon: 'book', tone: 'grey' };
    case 'site': return { icon: 'search', tone: 'green' };
    case 'mail': return { icon: 'mail', tone: 'blue' };
    case 'connectors': return { icon: 'plug', tone: 'green' };
    case 'academic': return { icon: 'cap', tone: 'orange' };
    case 'example': return { icon: 'spark', tone: 'grey' };
    default: return { icon: 'plug', tone: 'grey' };
  }
}

/** Класс тона плашки: `tone-<цвет>` — стили в theme/tokens.css. */
export function serviceToneClass(id: string): string {
  return `tone-${serviceAppearance(id).tone}`;
}
