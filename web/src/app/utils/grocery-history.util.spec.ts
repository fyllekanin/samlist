import { describe, expect, it } from 'vitest';
import { GroceryHistory, historyItemText, readGroceryHistory, recordAdded, recordChecked, withPreferences } from './grocery-history.util';
import { withDetails } from './grocery.util';

describe('grocery history', () => {
  it('counts an item once per time it is added, whatever its amount', () => {
    let h = recordAdded({}, 'Milk — 2 liter (Arla)', 1);
    h = recordAdded(h, 'milk', 2);
    h = recordChecked(h, 'Milk — 1 liter', 3);
    expect(h).toEqual({ milk: { name: 'Milk', amount: '2 liter', note: 'Arla', count: 2, addedAt: 2, checkedAt: 3 } });
    expect(historyItemText(h['milk'])).toBe('Milk — 2 liter (Arla)');
  });

  it('preferences replace the usual amount and comment', () => {
    const h = withPreferences(recordAdded({}, 'Milk — 2 liter (Arla)', 1), 'Milk', { favorite: true, everyDays: 7 }, 2);
    expect(historyItemText(h['milk'])).toBe('Milk');
    expect(h['milk']).toMatchObject({ favorite: true, everyDays: 7, count: 1 });
  });

  it('forgets the oldest when it gets long, never a favorite or what is bought regularly', () => {
    let h: GroceryHistory = withPreferences({}, 'Coffee', { favorite: true, everyDays: null }, 0);
    h = withPreferences(h, 'Soap', { favorite: false, everyDays: 30 }, 0);
    for (let i = 1; i <= 700; i++) h = recordAdded(h, `Thing ${i}`, i);
    expect(Object.keys(h)).toHaveLength(600);
    expect(h['coffee'] && h['soap'] && h['thing 700']).toBeTruthy();
    expect(h['thing 1']).toBeUndefined();
  });

  it('broken storage is an empty history', () => {
    for (const raw of [null, '', 'x', 'null', '[]', '{"a":null,"b":{"name":1}}']) expect(readGroceryHistory(raw)).toEqual({});
  });
});

describe('item details', () => {
  it('a comment can hold anything and stays one comment on one line', () => {
    expect(withDetails('Milk — 1 liter (Arla)', '2 liter', 'Oatly (barista)\nedition')).toBe('Milk — 2 liter (Oatly barista edition)');
    expect(withDetails('Milk — 1 liter (Arla)', '', '')).toBe('Milk');
    expect(withDetails('Milk', '', ' organic ')).toBe('Milk (organic)');
  });
});
