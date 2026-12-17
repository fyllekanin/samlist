import { Component, inject, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';

/** Landing page shown before the user connects a cloud or starts without one. */
@Component({
  selector: 'sl-landing',
  standalone: true,
  imports: [RouterLink],
  templateUrl: './landing.component.html',
  styleUrl: './landing.component.css',
})
export class LandingComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);

  readonly openCloud = output<void>();
}
