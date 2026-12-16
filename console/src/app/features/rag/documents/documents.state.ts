import { Injectable } from '@angular/core';
import { DocumentRow } from './documents.model';

export interface DocumentsListSnapshot {
  searchQuery: string;
  statusFilter: string;
  page: number;
  cursors: (number | undefined)[];
  items: DocumentRow[];
  hasMore: boolean;
}

/** Состояние списка документов, чтобы возврат из статьи вёл на ту же страницу и с теми же фильтрами. */
@Injectable({
  providedIn: 'root',
})
export class DocumentsListState {
  private current: DocumentsListSnapshot | null = null;

  get snapshot(): DocumentsListSnapshot | null {
    return this.current;
  }

  save(snapshot: DocumentsListSnapshot): void {
    this.current = {
      ...snapshot,
      cursors: [...snapshot.cursors],
      items: [...snapshot.items],
    };
  }
}
