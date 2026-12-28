/** One key per item: its text, and which one of them if the same thing is there twice */
export function itemKeys(items: readonly { text: string }[]): string[] {
  const seen = new Map<string, number>();
  return items.map((i) => {
    const text = i.text.trim().replace(/\s+/g, ' ').toLowerCase();
    const nth = seen.get(text) ?? 0;
    seen.set(text, nth + 1);
    return `${text}#${nth}`;
  });
}
