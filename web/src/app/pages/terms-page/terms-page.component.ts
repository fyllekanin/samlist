import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { I18nService } from '../../services/i18n.service';

@Component({
  selector: 'sl-terms-page',
  standalone: true,
  imports: [RouterLink],
  template: `
    <main class="main-content">
      <article class="legal-card">
        <div>
          <a routerLink="/" class="inline-link">← {{ i18n.t().back }}</a>
        </div>
        <div>
          <h1>{{ i18n.t().termsTitle }}</h1>
          <div class="muted" style="margin-top: 4px;">{{ i18n.t().termsUpdated }}</div>
        </div>

        @for (section of i18n.t().termsSections; track section.heading) {
          <section class="legal-section">
            <h2>{{ section.heading }}</h2>
            <p>{{ section.body }}</p>
          </section>
        }
      </article>
    </main>
  `,
})
export class TermsPageComponent {
  readonly i18n = inject(I18nService);
}
