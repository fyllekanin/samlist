import type { Translations } from '../services/i18n.service';

const MINUTE = 60_000;

/** "5 min ago"; a date once it is a week old. Same steps as Android `formatRelativeTimestamp` */
export function relativeTime(at: number, now: number, t: Translations, lang: string): string {
  const minutes = Math.floor(Math.max(0, now - at) / MINUTE);
  if (minutes < 1) return t.timeJustNow;
  if (minutes < 60) return t.timeMinutesAgo(minutes);
  const hours = Math.floor(minutes / 60);
  if (hours < 24) return t.timeHoursAgo(hours);
  const days = Math.floor(hours / 24);
  if (days === 1) return t.timeYesterday;
  if (days < 7) return t.timeDaysAgo(days);
  return new Date(at).toLocaleDateString(lang, { dateStyle: 'medium' });
}
