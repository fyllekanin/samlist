import { Component, HostListener, computed, inject, input, output, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { I18nService } from '../../services/i18n.service';

export interface PickerRow {
  id: string;
  label: string;
  hint?: string;
  /** Where the list already is */
  current?: boolean;
  testId?: string;
}

/** Choose one from a list of any length (a collection, another list): scrolls, with a search field when it is long. */
@Component({
  selector: 'sl-picker-modal',
  standalone: true,
  imports: [FormsModule],
  templateUrl: './picker-modal.component.html',
  styleUrl: './picker-modal.component.css',
})
export class PickerModalComponent {
  readonly i18n = inject(I18nService);

  readonly heading = input.required<string>();
  readonly rows = input.required<PickerRow[]>();
  /** Shows a row that makes a new one */
  readonly createLabel = input<string | null>(null);

  readonly picked = output<string>();
  readonly create = output<void>();
  readonly closed = output<void>();

  readonly filter = signal('');
  readonly visible = computed(() => {
    const q = this.filter().trim().toLowerCase();
    return this.rows().filter((r) => !q || r.label.toLowerCase().includes(q));
  });

  @HostListener('window:keydown.escape')
  close(): void {
    this.closed.emit();
  }
}
