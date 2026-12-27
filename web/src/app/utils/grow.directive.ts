import { DestroyRef, Directive, ElementRef, afterRenderEffect, inject, input } from '@angular/core';

/**
 * Makes a textarea as tall as its text. Browsers that know `field-sizing` do this themselves; older ones (many iPhones)
 * would only show the first line.
 */
@Directive({ selector: 'textarea[slGrow]', host: { '(input)': 'fit()' } })
export class GrowDirective {
  /** The text it shows, to follow changes made elsewhere */
  readonly slGrow = input<string>('');
  private readonly el = inject<ElementRef<HTMLTextAreaElement>>(ElementRef).nativeElement;
  private readonly isNeeded = !CSS.supports('field-sizing', 'content');

  constructor() {
    if (!this.isNeeded) return;
    afterRenderEffect(() => {
      this.slGrow();
      requestAnimationFrame(() => this.fit()); // ngModel writes the text a moment later
    });
    // Also when it comes into view, or the phone is turned
    let width = 0;
    const observer = new ResizeObserver(() => {
      if (this.el.clientWidth === width) return;
      width = this.el.clientWidth;
      requestAnimationFrame(() => this.fit());
    });
    observer.observe(this.el);
    inject(DestroyRef).onDestroy(() => observer.disconnect());
  }

  fit(): void {
    if (!this.isNeeded || !this.el.clientWidth) return;
    this.el.style.height = 'auto';
    this.el.style.height = `${this.el.scrollHeight}px`;
  }
}
