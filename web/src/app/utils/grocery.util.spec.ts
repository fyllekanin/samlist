import { describe, expect, it } from 'vitest';
import { formatGroceryItem, parseExistingGroceryItem, parseQuickGroceryInput } from './grocery.util';

describe('grocery item text', () => {
  it('parses a quantity in front or behind', () => {
    expect(parseQuickGroceryInput('2 liter mjölk')).toEqual({ name: 'Mjölk', quantity: '2 liter' });
    expect(parseQuickGroceryInput('nötfärs 800g')).toEqual({ name: 'Nötfärs', quantity: '800 g' });
    expect(parseQuickGroceryInput('3 äpplen')).toEqual({ name: 'Äpplen', quantity: '3 st' });
  });

  it('leaves plain names alone apart from the capital', () => {
    expect(parseQuickGroceryInput('bananer')).toEqual({ name: 'Bananer' });
  });

  it('round-trips the "name — quantity (note)" format', () => {
    const text = formatGroceryItem('Mjölk', '2 liter', 'laktosfri');
    expect(text).toBe('Mjölk — 2 liter (laktosfri)');
    expect(parseExistingGroceryItem(text)).toEqual({ name: 'Mjölk', quantity: '2 liter', note: 'laktosfri' });
  });
});
