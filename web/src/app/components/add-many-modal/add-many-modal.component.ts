import { Component, DestroyRef, ElementRef, HostListener, computed, effect, inject, input, output, signal, viewChild } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { I18nService } from '../../services/i18n.service';
import { parseAddMany } from '../../utils/add-many.util';

/** `ask`: where the question can be filled in from a link. Gemini has no such link, so there it is pasted. */
export const AI_SITES = [
  { name: 'ChatGPT', open: 'https://chatgpt.com/', ask: 'https://chatgpt.com/?q=' },
  { name: 'Gemini', open: 'https://gemini.google.com/app', ask: null },
  { name: 'Claude', open: 'https://claude.ai/new', ask: 'https://claude.ai/new?q=' },
] as const;

/** Longer questions than this may not survive in a link; they are pasted instead */
const MAX_LINK_LENGTH = 6000;

/**
 * "Add many": write or paste a lot at once (or have an AI app write it), then tick what to add.
 * Nothing goes to an AI except the text the person wrote here, and only when they pick one.
 */
@Component({
  selector: 'sl-add-many-modal',
  standalone: true,
  imports: [FormsModule],
  templateUrl: './add-many-modal.component.html',
  styleUrl: './add-many-modal.component.css',
})
export class AddManyModalComponent {
  readonly i18n = inject(I18nService);
  readonly box = viewChild<ElementRef<HTMLTextAreaElement>>('box');

  /** Whether the list already has this (it would be skipped) */
  readonly isOnList = input.required<(text: string) => boolean>();
  readonly added = output<string[]>();
  readonly closed = output<void>();

  readonly step = signal<'write' | 'ask' | 'choose'>('write');
  readonly text = signal('');
  /** The question sent to an AI, while waiting for its answer */
  readonly asked = signal<string | null>(null);
  readonly hint = signal('');
  /** The part of the page above the keyboard */
  readonly visible = signal<{ top: number; height: number } | null>(null);
  /** Rows whose tick the person changed */
  private readonly flipped = signal<ReadonlySet<string>>(new Set());

  readonly rows = computed(() =>
    parseAddMany(this.text(), this.i18n.t().addManyAnd).map((r) => {
      const onList = this.isOnList()(r.text);
      return { text: r.text, onList, on: (r.on && !onList) !== this.flipped().has(r.text) };
    })
  );
  readonly chosen = computed(() => this.rows().filter((r) => r.on));
  readonly question = computed(() => this.i18n.t().addManyPrompt(this.text().trim()));
  readonly sites = computed(() => {
    const q = encodeURIComponent(this.question());
    return AI_SITES.map((s) => ({ name: s.name, url: s.ask && q.length <= MAX_LINK_LENGTH ? s.ask + q : s.open }));
  });

  constructor() {
    // Not on touch screens: the keyboard would cover half the box before they chose to write
    const touch = window.matchMedia('(pointer: coarse)').matches;
    if (touch) (document.activeElement as HTMLElement | null)?.blur(); // what they were typing in behind the box
    effect(() => {
      if (this.step() === 'write' && !touch) this.box()?.nativeElement.focus();
    });

    // Phone keyboards lie on top of the page: fit above it, so the buttons stay in reach
    const viewport = window.visualViewport;
    const fit = () => this.visible.set(viewport ? { top: viewport.offsetTop, height: viewport.height } : null);
    fit();
    viewport?.addEventListener('resize', fit);
    viewport?.addEventListener('scroll', fit);
    inject(DestroyRef).onDestroy(() => {
      viewport?.removeEventListener('resize', fit);
      viewport?.removeEventListener('scroll', fit);
    });
  }

  onType(text: string): void {
    this.text.set(text);
    this.hint.set('');
  }

  async paste(): Promise<void> {
    let pasted: string;
    try {
      pasted = await navigator.clipboard.readText();
    } catch {
      // The browser doesn't allow reading it, or the person said no
      this.hint.set(this.i18n.t().addManyPasteSelf);
      this.box()?.nativeElement.focus();
      return;
    }
    if (!pasted.trim()) {
      this.hint.set(this.i18n.t().addManyPasteEmpty);
      return;
    }
    if (this.asked() !== null) {
      this.useAnswer(pasted);
      return;
    }
    const before = this.text().trimEnd();
    this.text.set(before ? `${before}\n${pasted}` : pasted);
    this.choose();
  }

  /** Pasting by hand: the answer takes the place of the question, wherever the cursor was */
  onBoxPaste(event: ClipboardEvent): void {
    const pasted = event.clipboardData?.getData('text/plain') ?? '';
    if (this.asked() === null || !pasted.trim()) return;
    event.preventDefault();
    this.useAnswer(pasted);
  }

  private useAnswer(answer: string): void {
    const flat = (s: string | null) => (s ?? '').replace(/\s+/g, ' ').trim();
    if (flat(answer) === flat(this.asked())) {
      this.hint.set(this.i18n.t().addManyPasteOld);
      return;
    }
    this.text.set(answer);
    this.asked.set(null);
    this.choose();
  }

  ask(): void {
    if (!this.text().trim()) {
      this.hint.set(this.i18n.t().addManyAskFirst);
      this.box()?.nativeElement.focus();
      return;
    }
    this.hint.set('');
    this.step.set('ask');
  }

  /** Runs as the link opens the AI in a new tab */
  onAsk(): void {
    const question = this.question();
    void navigator.clipboard?.writeText(question).catch(() => undefined);
    this.asked.set(question);
    this.step.set('write');
  }

  choose(): void {
    if (this.rows().length === 0) return;
    this.hint.set('');
    this.flipped.set(new Set());
    this.step.set('choose');
  }

  flip(text: string): void {
    this.flipped.update((prev) => {
      const next = new Set(prev);
      if (!next.delete(text)) next.add(text);
      return next;
    });
  }

  /** Everything that isn't on the list yet, or nothing */
  setAll(on: boolean): void {
    for (const r of this.rows()) if (r.on !== (on && !r.onList)) this.flip(r.text);
  }

  add(): void {
    const texts = this.chosen().map((r) => r.text);
    if (texts.length > 0) this.added.emit(texts);
  }

  /** A click beside the box must not throw away what someone wrote */
  onBackdrop(): void {
    if (!this.text().trim()) this.closed.emit();
  }

  @HostListener('window:keydown.escape')
  back(): void {
    if (this.step() === 'write') this.closed.emit();
    else this.step.set('write');
  }
}
