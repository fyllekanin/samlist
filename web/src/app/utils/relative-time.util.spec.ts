import { describe, expect, it } from 'vitest';
import { TRANSLATIONS as en } from '../services/i18n-locales/en';
import { relativeTime } from './relative-time.util';

describe('relativeTime', () => {
  const now = Date.UTC(2026, 11, 29, 12);
  const min = 60_000;
  it.each([
    [0, 'Just now'],
    [-5 * min, 'Just now'],
    [59 * min, '59 min ago'],
    [60 * min, '1h ago'],
    [24 * 60 * min, 'Yesterday'],
    [3 * 24 * 60 * min, '3d ago'],
    [8 * 24 * 60 * min, 'Dec 21, 2026'],
  ])('%d ms ago', (ago, expected) => expect(relativeTime(now - ago, now, en, 'en')).toBe(expected));
});
