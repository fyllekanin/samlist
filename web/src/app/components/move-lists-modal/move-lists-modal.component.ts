import { Component, HostListener, computed, effect, inject, signal, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { Note } from '../../models/samlist.models';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';

/**
 * Moving lists into / out of collections: picking existing lists for a collection, and the question asked when a move
 * changes who can see a list. State and rules: `store.moves`.
 */
@Component({
  selector: 'sl-move-lists-modal',
  standalone: true,
  imports: [FormsModule],
  templateUrl: './move-lists-modal.component.html',
  styleUrl: './move-lists-modal.component.css',
})
export class MoveListsModalComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);

  readonly picked = signal<ReadonlySet<string>>(new Set());
  readonly filter = signal('');
  readonly stopLinks = signal(false);

  readonly allCandidates = computed(() => {
    const target = this.store.moves.pickingFor();
    return target ? this.store.moves.candidates(target) : [];
  });
  readonly candidates = computed(() => {
    const q = this.filter().trim().toLowerCase();
    return this.allCandidates().filter((n) => !q || n.title.toLowerCase().includes(q));
  });
  readonly question = this.store.moves.question;

  private readonly resetPicker = effect(() => {
    this.store.moves.pickingFor();
    untracked(() => {
      this.picked.set(new Set());
      this.filter.set('');
    });
  });
  private readonly resetChoice = effect(() => {
    if (!this.store.moves.pending()) return;
    untracked(() => this.stopLinks.set(false));
  });

  collectionTitle(id: string | null): string | null {
    return this.store.collections().find((c) => c.id === id)?.title ?? null;
  }

  name(note: Note): string {
    return note.title || this.i18n.t().types[note.type];
  }

  toggle(id: string): void {
    const next = new Set(this.picked());
    if (!next.delete(id)) next.add(id);
    this.picked.set(next);
  }

  addPicked(): void {
    const target = this.store.moves.pickingFor();
    const ids = [...this.picked()];
    if (!target || ids.length === 0) return;
    this.store.moves.pickingFor.set(null);
    this.store.moves.request(ids, target);
  }

  @HostListener('window:keydown.escape')
  close(): void {
    this.store.moves.pickingFor.set(null);
    this.store.moves.pending.set(null);
  }
}
