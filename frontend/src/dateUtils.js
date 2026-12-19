/**
 * YYYY-MM-DD for the given date in the browser's own time zone.
 *
 * Deliberately not `date.toISOString().slice(0, 10)`: that is the UTC date, which for
 * users in India (UTC+5:30) is still "yesterday" between midnight and 05:30. Date inputs
 * defaulted that way silently excluded the current day's records (e.g. an Audit Trail
 * search right after midnight missed edits made minutes earlier) and backdated dispatches.
 */
export const localDateStr = (date = new Date()) => {
    const y = date.getFullYear();
    const m = String(date.getMonth() + 1).padStart(2, '0');
    const d = String(date.getDate()).padStart(2, '0');
    return `${y}-${m}-${d}`;
};
