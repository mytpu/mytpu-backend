import { Injectable } from '@angular/core';
import { DocumentRow } from './documents.model';

export interface DocumentsListSnapshot {
  searchQuery: string;
  statusFilter: string;
  page: number;
  total: number;
  items: DocumentRow[];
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
      items: [...snapshot.items],
    };
  }
}
