import { Component, HostListener, computed, inject, input, linkedSignal, output } from '@angular/core';
import { I18nService } from '../../services/i18n.service';
import { hasUnit, stepAmount, unitChoices, withUnit } from '../../utils/amount.util';

/** What a grocery item has besides its amount */
export interface GroceryDetails {
  comment: string;
  favorite: boolean;
  /** Buy again every so many days */
  everyDays: number | null;
}

export interface AmountResult {
  /** Empty = no amount */
  amount: string;
  grocery: GroceryDetails | null;
}

/** How much of one item: plus and minus, the usual units, or typed. For a grocery also its brand, and how often it is bought */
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
  readonly grocery = input<GroceryDetails | null>(null);

  readonly saved = output<AmountResult>();
  readonly closed = output<void>();

  // Starts at 1 where it is only about how many; a grocery may be opened for its brand
  readonly amount = linkedSignal(() => this.current() || (this.grocery() ? '' : stepAmount('', true, this.i18n.lang())));
  readonly comment = linkedSignal(() => this.grocery()?.comment ?? '');
  readonly favorite = linkedSignal(() => this.grocery()?.favorite ?? false);
  readonly everyDays = linkedSignal(() => this.grocery()?.everyDays ?? null);

  readonly units = computed(() =>
    unitChoices(this.i18n.lang()).map((choice) => ({ choice, label: choice[0], on: hasUnit(this.amount(), choice) }))
  );
  readonly repeats = computed(() => {
    const t = this.i18n.t();
    return [
      { days: null, label: t.repeatOff },
      { days: 7, label: t.repeatWeekly },
      { days: 14, label: t.repeatTwoWeeks },
      { days: 30, label: t.repeatMonthly },
    ];
  });

  step(up: boolean): void {
    this.amount.update((a) => stepAmount(a, up, this.i18n.lang()));
  }

  chooseUnit(choice: [string, string]): void {
    this.amount.update((a) => withUnit(a, choice, this.i18n.lang()));
  }

  save(amount = this.amount()): void {
    const grocery = this.grocery() && { comment: this.comment(), favorite: this.favorite(), everyDays: this.everyDays() };
    this.saved.emit({ amount, grocery });
  }

  @HostListener('window:keydown.escape')
  close(): void {
    this.closed.emit();
  }
}
