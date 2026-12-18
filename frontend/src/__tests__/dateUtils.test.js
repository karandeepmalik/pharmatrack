import { localDateStr } from '../dateUtils';

describe('localDateStr', () => {
    test('formats a date as YYYY-MM-DD using local calendar fields', () => {
        // 03:47 local time on 19 Dec: in IST this is still 18 Dec in UTC, which is exactly the
        // case toISOString().slice(0, 10) got wrong.
        expect(localDateStr(new Date(2026, 11, 19, 3, 47))).toBe('2026-12-19');
    });

    test('zero-pads single-digit months and days', () => {
        expect(localDateStr(new Date(2026, 0, 5, 23, 59))).toBe('2026-01-05');
    });

    test('defaults to today', () => {
        const now = new Date();
        const expected = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}-${String(now.getDate()).padStart(2, '0')}`;
        expect(localDateStr()).toBe(expected);
    });
});
