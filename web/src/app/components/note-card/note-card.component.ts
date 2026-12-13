import { Component, computed, inject, input, output } from '@angular/core';
import { Note } from '../../models/samlist.models';
import { I18nService } from '../../services/i18n.service';

@Component({
  selector: 'sl-note-card',
  standalone: true,
  template: `
    <article class="card" [class]="'card card-color-' + note().color" (click)="open.emit()">
      <div class="card-header">
        <span style="color: var(--primary); font-size: 1rem;">
          @switch (note().type) {
            @case ('checklist') { ☑ }
            @case ('bullet') { • }
            @default { ≡ }
          }
        </span>
        <div class="card-title">{{ note().title || i18n.t().types[note().type] }}</div>
        <button
          type="button"
          class="btn btn-ghost"
          (click)="onPinClick($event)"
          title="Pin"
        >
          <span [style.opacity]="note().isPinned ? 1 : 0.35">📌</span>
        </button>
      </div>

      @if (note().type === 'checklist') {
        <div class="preview-list">
          @if (note().parsed.items.length === 0) {
            <span class="muted">—</span>
          } @else {
            @for (item of previewChecklistItems(); track item.id) {
              <div class="preview-item" [class.done]="item.isChecked">
                <span>{{ item.isChecked ? '☑' : '☐' }}</span>
                <span>{{ item.text }}</span>
              </div>
            }
            <div class="progress-track">
              <div class="progress-fill" [style.width.%]="progressPercent()"></div>
            </div>
            <span class="muted">{{ i18n.t().doneSummary(doneCount(), note().parsed.items.length) }}</span>
          }
        </div>
      } @else if (note().type === 'bullet') {
        <div class="preview-list">
          @for (item of note().parsed.items.slice(0, 4); track item.id) {
            <div class="preview-item">• {{ item.text }}</div>
          }
        </div>
      } @else {
        <div class="muted" style="white-space: pre-line; max-height: 72px; overflow: hidden;">
          {{ note().parsed.plainText.trim() || '—' }}
        </div>
      }

      <div class="card-footer">
        <div class="chip-row">
          @if (isShared()) {
            <span
              class="pill"
              [class.pill-primary]="note().shareDirection === 'shared_with_me'"
              [class.pill-secondary]="note().shareDirection !== 'shared_with_me'"
            >
              👥
              @if (note().shareDirection === 'shared_with_me') {
                {{ i18n.t().sharedBy(note().ownerName || 'Collaborator') }}
              } @else if (note().sharedWith.length > 0) {
                {{ i18n.t().sharedWith(note().sharedWith) }}
              } @else {
                {{ i18n.t().tabShared }}
              }
            </span>
          }
          @if (note().category !== 'none') {
            <span class="pill pill-tertiary">
              @if (note().category === 'grocery') { 🛒 }
              {{ i18n.t().categories[note().category] }}
            </span>
          }
        </div>
      </div>
    </article>
  `,
})
export class NoteCardComponent {
  readonly i18n = inject(I18nService);
  readonly note = input.required<Note>();
  readonly open = output<void>();
  readonly togglePin = output<void>();

  readonly isShared = computed(
    () => this.note().shareDirection !== 'personal' || this.note().sharedWith.length > 0
  );

  readonly doneCount = computed(() => this.note().parsed.items.filter((i) => i.isChecked).length);

  readonly progressPercent = computed(() => {
    const total = this.note().parsed.items.length;
    return total === 0 ? 0 : Math.round((this.doneCount() / total) * 100);
  });

  readonly previewChecklistItems = computed(() =>
    [...this.note().parsed.items]
      .sort((a, b) => Number(a.isChecked) - Number(b.isChecked))
      .slice(0, 4)
  );

  onPinClick(e: MouseEvent): void {
    e.stopPropagation();
    this.togglePin.emit();
  }
}
