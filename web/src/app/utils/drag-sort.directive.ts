import { Directive, ElementRef, OnDestroy, inject, output } from '@angular/core';

export interface DragSortDrop {
  id: string;
  /** What it was dropped in front of; null = last */
  beforeId: string | null;
}

interface Row {
  el: HTMLElement;
  id: string;
  isGroup: boolean;
  top: number;
  bottom: number;
}

interface Drag {
  handle: HTMLElement;
  pointerId: number;
  startY: number;
  lastY: number;
  scroller: HTMLElement;
  startScroll: number;
  /** The dragged row; for a group also the rows in it */
  block: Row[];
  /** What it can be moved past: rows, or whole groups */
  before: Row[][];
  after: Row[][];
  height: number;
  started: boolean;
  frame: number;
}

const EDGE = 70;

/**
 * Drag rows by their handle (mouse, touch or pen). Rows inside are marked `data-sort-id`, a group's heading also
 * `data-sort-group`, the handle `data-drag-handle`. Only the drawing moves until the row is let go.
 */
@Directive({ selector: '[slDragSort]', standalone: true, host: { '(pointerdown)': 'onDown($event)' } })
export class DragSortDirective implements OnDestroy {
  readonly slDragSort = output<DragSortDrop>();
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef).nativeElement;
  private drag: Drag | null = null;
  private endedAt = 0;

  onDown(event: PointerEvent): void {
    const handle = (event.target as HTMLElement).closest<HTMLElement>('[data-drag-handle]');
    if (!handle || this.drag || event.button !== 0) return;
    const rows = this.rows();
    const at = rows.findIndex((r) => r.el.contains(handle));
    if (at < 0) return;
    const nextGroup = (from: number) => {
      const i = rows.findIndex((r, n) => n >= from && r.isGroup);
      return i < 0 ? rows.length : i;
    };
    const end = rows[at].isGroup ? nextGroup(at + 1) : at + 1;
    const units = (list: Row[]): Row[][] => {
      if (!rows[at].isGroup) return list.map((r) => [r]);
      const groups: Row[][] = [];
      for (const r of list) {
        // Rows above the first group are in none: each can be passed on its own
        if (r.isGroup || !groups.at(-1)?.[0].isGroup) groups.push([r]);
        else groups.at(-1)!.push(r);
      }
      return groups;
    };
    const block = rows.slice(at, end);
    const scroller = this.scrollParent();
    const last = block[block.length - 1];
    const gap = end < rows.length ? rows[end].top - last.bottom : at > 0 ? block[0].top - rows[at - 1].bottom : 0;
    this.drag = {
      handle,
      pointerId: event.pointerId,
      startY: event.clientY,
      lastY: event.clientY,
      scroller,
      startScroll: scroller.scrollTop,
      block,
      before: units(rows.slice(0, at)),
      after: units(rows.slice(end)),
      height: last.bottom - block[0].top + gap,
      started: false,
      frame: 0,
    };
    handle.setPointerCapture(event.pointerId);
    handle.addEventListener('pointermove', this.onMove);
    handle.addEventListener('pointerup', this.onUp);
    handle.addEventListener('pointercancel', this.onCancel);
    document.addEventListener('keydown', this.onKey, true);
  }

  constructor() {
    // Letting go also counts as a click on the handle, which would open the arrows
    const onClick = (event: MouseEvent) => {
      if (Date.now() - this.endedAt < 80) event.stopPropagation();
    };
    this.host.addEventListener('click', onClick, true);
  }

  ngOnDestroy(): void {
    this.finish();
  }

  private rows(): Row[] {
    return [...this.host.querySelectorAll<HTMLElement>('[data-sort-id]')].map((el) => {
      const { top, bottom } = el.getBoundingClientRect();
      return { el, id: el.dataset['sortId']!, isGroup: 'sortGroup' in el.dataset, top, bottom };
    });
  }

  private scrollParent(): HTMLElement {
    for (let el = this.host.parentElement; el; el = el.parentElement) {
      if (/auto|scroll/.test(getComputedStyle(el).overflowY) && el.scrollHeight > el.clientHeight) return el;
    }
    return document.scrollingElement as HTMLElement;
  }

  private readonly onMove = (event: PointerEvent): void => {
    const d = this.drag;
    if (!d || event.pointerId !== d.pointerId) return;
    d.lastY = event.clientY;
    if (!d.started) {
      if (Math.abs(d.lastY - d.startY) < 5) return;
      d.started = true;
      for (const r of d.block) r.el.classList.add('sl-dragging');
      this.host.classList.add('sl-sorting');
      d.frame = requestAnimationFrame(this.autoScroll);
    }
    this.draw();
  };

  /** Near the top or bottom edge the list scrolls along */
  private readonly autoScroll = (): void => {
    const d = this.drag;
    if (!d) return;
    const box = d.scroller.getBoundingClientRect();
    const top = Math.max(0, box.top);
    const bottom = Math.min(window.innerHeight, box.bottom);
    const speed = d.lastY < top + EDGE ? d.lastY - top - EDGE : d.lastY > bottom - EDGE ? d.lastY - bottom + EDGE : 0;
    if (speed !== 0) {
      d.scroller.scrollTop += speed / 6;
      this.draw();
    }
    d.frame = requestAnimationFrame(this.autoScroll);
  };

  private distance(d: Drag): number {
    return d.lastY - d.startY + d.scroller.scrollTop - d.startScroll;
  }

  private passed(d: Drag): { before: Row[][]; after: Row[][] } {
    const dy = this.distance(d);
    const middle = (unit: Row[]) => (unit[0].top + unit[unit.length - 1].bottom) / 2;
    const top = d.block[0].top + dy;
    const bottom = d.block[d.block.length - 1].bottom + dy;
    return { before: d.before.filter((u) => top < middle(u)), after: d.after.filter((u) => bottom > middle(u)) };
  }

  private draw(): void {
    const d = this.drag!;
    const passed = this.passed(d);
    const shift = (units: Row[][], hit: Row[][], by: number) => {
      for (const unit of units) for (const r of unit) r.el.style.transform = hit.includes(unit) ? `translateY(${by}px)` : '';
    };
    for (const r of d.block) r.el.style.transform = `translateY(${this.distance(d)}px)`;
    shift(d.before, passed.before, d.height);
    shift(d.after, passed.after, -d.height);
  }

  private readonly onUp = (): void => {
    const d = this.drag;
    if (!d) return;
    let drop: DragSortDrop | null = null;
    if (d.started) {
      const { before, after } = this.passed(d);
      const id = d.block[0].id;
      if (before.length > 0) drop = { id, beforeId: before[0][0].id };
      else if (after.length > 0) drop = { id, beforeId: d.after[after.length]?.[0].id ?? null };
      this.endedAt = Date.now();
    }
    this.finish();
    if (drop) this.slDragSort.emit(drop);
  };

  private readonly onCancel = (): void => this.finish();

  private readonly onKey = (event: KeyboardEvent): void => {
    if (event.key !== 'Escape' || !this.drag?.started) return;
    event.stopPropagation();
    this.finish();
  };

  private finish(): void {
    const d = this.drag;
    if (!d) return;
    this.drag = null;
    cancelAnimationFrame(d.frame);
    d.handle.removeEventListener('pointermove', this.onMove);
    d.handle.removeEventListener('pointerup', this.onUp);
    d.handle.removeEventListener('pointercancel', this.onCancel);
    document.removeEventListener('keydown', this.onKey, true);
    this.host.classList.remove('sl-sorting');
    for (const r of [...d.block, ...d.before.flat(), ...d.after.flat()]) {
      r.el.style.transform = '';
      r.el.classList.remove('sl-dragging');
    }
  }
}
