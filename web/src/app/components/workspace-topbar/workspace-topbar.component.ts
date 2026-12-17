import { Component, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { ThemeService } from '../../services/theme.service';
import { I18nService } from '../../services/i18n.service';
import { SamlistStoreService } from '../../services/samlist-store.service';

/** Top bar: brand, Focus/Board switch, offline badge, cloud account / sync, theme and language. */
@Component({
  selector: 'sl-workspace-topbar',
  standalone: true,
  imports: [RouterLink],
  templateUrl: './workspace-topbar.component.html',
  styleUrl: './workspace-topbar.component.css',
})
export class WorkspaceTopbarComponent {
  readonly store = inject(SamlistStoreService);
  readonly i18n = inject(I18nService);
  readonly theme = inject(ThemeService);

  readonly desktopView = input.required<'split' | 'board'>();
  readonly viewChange = output<'split' | 'board'>();
  readonly brandClick = output<void>();
  readonly openCloud = output<void>();
}
