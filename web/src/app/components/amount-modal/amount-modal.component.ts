import { Component, HostListener, computed, inject, input, linkedSignal, output } from '@angular/core';
import { I18nService } from '../../services/i18n.service';
import { hasUnit, stepAmount, unitChoices, withUnit } from '../../utils/amount.util';

/** How much of one item: plus and minus, the usual units, or typed */
@Component({
  selector: 'sl-amount-modal',
  standalone: true,
  templateUrl: './amount-modal.component.html',
  styleUrl: './amount-modal.component.css',
})
export class AmountModalComponent {
  readonly i18n = inject(I18nService);

  readonly itemName = input.required<string>();
  readonly current = input.required<string>();

  /** Empty = no amount */
  readonly saved = output<string>();
  readonly closed = output<void>();

  // Starts at 1: most people open this to say how many
  readonly amount = linkedSignal(() => this.current() || stepAmount('', true, this.i18n.lang()));
  readonly units = computed(() =>
    unitChoices(this.i18n.lang()).map((choice) => ({ choice, label: choice[0], on: hasUnit(this.amount(), choice) }))
  );

  step(up: boolean): void {
    this.amount.update((a) => stepAmount(a, up, this.i18n.lang()));
  }

  chooseUnit(choice: [string, string]): void {
    this.amount.update((a) => withUnit(a, choice, this.i18n.lang()));
  }

  @HostListener('window:keydown.escape')
  close(): void {
    this.closed.emit();
  }
}
