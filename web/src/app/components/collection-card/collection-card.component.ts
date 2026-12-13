import { Component, computed, inject, input, output } from '@angular/core';
import { Note, NoteCollection } from '../../models/samlist.models';
import { I18nService } from '../../services/i18n.service';

@Component({
  selector: 'sl-collection-card',
  standalone: true,
  template: `
    <article
      class="card card-collection"
      [class]="'card card-collection card-color-' + collection().color"
      (click)="open.emit()"
    >
      <div class="card-header">
        <span class="pill pill-primary" style="padding: 6px 8px; font-size: 0.95rem;">📁</span>
        <div style="flex: 1; min-width: 0;">
          <div class="card-title">{{ collection().title }}</div>
          <div class="muted">
            @if (childNotes().length === 1) {
              {{ i18n.t().listsCountOne }}
            } @else {
              {{ i18n.t().listsCountMany(childNotes().length) }}
            }
          </div>
        </div>
        <button type="button" class="btn btn-ghost" (click)="onPinClick($event)" title="Pin">
          <span [style.opacity]="collection().isPinned ? 1 : 0.35">📌</span>
        </button>
      </div>

      @if (childNotes().length > 0) {
        <div class="chip-row">
          @for (child of childNotes().slice(0, 4); track child.id) {
            <span class="pill pill-neutral">
              @switch (child.type) {
                @case ('checklist') { ☑ }
                @case ('bullet') { • }
                @default { ≡ }
              }
              {{ child.title || i18n.t().types[child.type] }}
            </span>
          }
        </div>
      }

      @if (isShared()) {
        <div class="card-footer">
          <span
            class="pill"
            [class.pill-primary]="collection().shareDirection === 'shared_with_me'"
            [class.pill-secondary]="collection().shareDirection !== 'shared_with_me'"
          >
            👥
            @if (collection().shareDirection === 'shared_with_me') {
              {{ i18n.t().sharedBy(collection().ownerName || 'Collaborator') }}
            } @else if (collection().sharedWith.length > 0) {
              {{ i18n.t().sharedWith(collection().sharedWith) }}
            } @else {
              {{ i18n.t().tabShared }}
            }
          </span>
        </div>
      }
    </article>
  `,
})
export class CollectionCardComponent {
  readonly i18n = inject(I18nService);
  readonly collection = input.required<NoteCollection>();
  readonly childNotes = input.required<Note[]>();
  readonly open = output<void>();
  readonly togglePin = output<void>();

  readonly isShared = computed(
    () => this.collection().shareDirection !== 'personal' || this.collection().sharedWith.length > 0
  );

  onPinClick(e: MouseEvent): void {
    e.stopPropagation();
    this.togglePin.emit();
  }
}
