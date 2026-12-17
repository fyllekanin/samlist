import { describe, expect, it } from 'vitest';
import { extractUrls, parseMarkdown, serializeMarkdown, splitPastedLines } from './markdown.util';

describe('parseMarkdown', () => {
  it('reads the header and checklist items', () => {
    const parsed = parseMarkdown(
      '<!-- samlist:type=checklist color=sage category=grocery pinned=true -->\n- [x] Milk\n- [ ] Bread\n'
    );
    expect(parsed.type).toBe('checklist');
    expect(parsed.color).toBe('sage');
    expect(parsed.category).toBe('grocery');
    expect(parsed.isPinned).toBe(true);
    expect(parsed.isArchived).toBe(false);
    expect(parsed.items.map((i) => [i.text, i.isChecked])).toEqual([
      ['Milk', true],
      ['Bread', false],
    ]);
  });

  it('tolerates hand edits: unknown attributes, CRLF, other checkbox marks', () => {
    const parsed = parseMarkdown('<!-- samlist:type=checklist color=nope extra=1 -->\r\n* [✓] Eggs\r\n[ ] Tea\r\n');
    expect(parsed.color).toBe('default');
    expect(parsed.items.map((i) => [i.text, i.isChecked])).toEqual([
      ['Eggs', true],
      ['Tea', false],
    ]);
  });

  it('infers the type when there is no header', () => {
    expect(parseMarkdown('- one\n- two').type).toBe('bullet');
    expect(parseMarkdown('Just some text').type).toBe('text');
  });

  it('round-trips through serializeMarkdown', () => {
    const raw = serializeMarkdown('checklist', {
      items: [
        { id: 'a', text: 'Milk', isChecked: true },
        { id: 'b', text: 'Bread', isChecked: false },
      ],
      color: 'sage',
      isArchived: true,
    });
    expect(raw).toBe('<!-- samlist:type=checklist color=sage archived=true -->\n- [x] Milk\n- [ ] Bread\n');
    const again = parseMarkdown(raw);
    expect(serializeMarkdown(again.type, { items: again.items, color: again.color, isArchived: again.isArchived })).toBe(raw);
  });

  it('keeps plain text as is', () => {
    const raw = serializeMarkdown('text', { plainText: 'line 1\nline 2\n\n' });
    expect(raw).toBe('<!-- samlist:type=text -->\nline 1\nline 2\n');
    expect(parseMarkdown(raw).plainText).toBe('line 1\nline 2');
  });
});

describe('helpers', () => {
  it('splitPastedLines drops bullets and blank lines', () => {
    expect(splitPastedLines('- milk\n\n* bread\n  eggs  ')).toEqual(['milk', 'bread', 'eggs']);
  });

  it('extractUrls finds links', () => {
    expect(extractUrls('see https://samlist.app/s/abc and http://x.io.')).toEqual(['https://samlist.app/s/abc', 'http://x.io']);
  });
});
