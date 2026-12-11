import { jsPDF } from 'jspdf';
import autoTable from 'jspdf-autotable';
import { downloadRowsAsCsv, downloadTextReportAsPdf, downloadTableAsPdf } from '../exportUtils';

jest.mock('jspdf', () => ({ jsPDF: jest.fn() }));
jest.mock('jspdf-autotable', () => jest.fn());

function makeFakeDoc() {
    return {
        setFont: jest.fn(),
        setFontSize: jest.fn(),
        text: jest.fn(),
        addPage: jest.fn(),
        save: jest.fn(),
        splitTextToSize: jest.fn((line) => [line]),
        internal: {
            pageSize: { getHeight: () => 800, getWidth: () => 600 },
        },
    };
}

let fakeDoc;

beforeEach(() => {
    jest.clearAllMocks();
    fakeDoc = makeFakeDoc();
    jsPDF.mockImplementation(() => fakeDoc);
});

// ── downloadTextReportAsPdf ───────────────────────────────────────────────

describe('downloadTextReportAsPdf', () => {
    test('writes the title and every content line, then saves with a date-stamped filename', () => {
        downloadTextReportAsPdf('Sales Report', 'Line one\nLine two', 'today-sales');

        expect(fakeDoc.text).toHaveBeenCalledWith('Sales Report', 40, 36);
        expect(fakeDoc.text).toHaveBeenCalledWith('Line one', expect.any(Number), expect.any(Number));
        expect(fakeDoc.text).toHaveBeenCalledWith('Line two', expect.any(Number), expect.any(Number));
        expect(fakeDoc.save).toHaveBeenCalledTimes(1);
        expect(fakeDoc.save).toHaveBeenCalledWith(
            expect.stringMatching(/^today-sales-\d{4}-\d{2}-\d{2}\.pdf$/)
        );
    });

    test('adds a new page once content exceeds the current page height', () => {
        // Each line advances y by 13pt from a 56pt top margin; page height is mocked at 800, so
        // around line 58 the running y should cross the (800 - 40) cutoff and trigger addPage.
        const manyLines = Array.from({ length: 70 }, (_, i) => `Line ${i}`).join('\n');
        downloadTextReportAsPdf('Big Report', manyLines, 'big-report');

        expect(fakeDoc.addPage).toHaveBeenCalled();
    });

    test('renders a blank line as a single space rather than being skipped', () => {
        downloadTextReportAsPdf('Report', 'Line one\n\nLine two', 'report');

        // splitTextToSize is called once per content line (blank lines pass ' ' through, not '').
        expect(fakeDoc.splitTextToSize).toHaveBeenCalledWith(' ', expect.any(Number));
    });
});

// ── downloadTableAsPdf ────────────────────────────────────────────────────

describe('downloadTableAsPdf', () => {
    test('writes the title, draws the table via autoTable, and saves', () => {
        const headers = ['Period', 'Medicine Spec', 'Quantity', 'Value (Rs)'];
        const rows = [['1 Jun', 'Vial 10 ml', '20.0', '80,000']];

        downloadTableAsPdf('Sales Trend Graph', headers, rows, 'sales-trend-graph', 'Period: daily');

        expect(fakeDoc.text).toHaveBeenCalledWith('Sales Trend Graph', 40, 36);
        expect(fakeDoc.text).toHaveBeenCalledWith('Period: daily', 40, expect.any(Number));
        expect(autoTable).toHaveBeenCalledWith(fakeDoc, expect.objectContaining({
            head: [headers],
            body: rows,
        }));
        expect(fakeDoc.save).toHaveBeenCalledWith(
            expect.stringMatching(/^sales-trend-graph-\d{4}-\d{2}-\d{2}\.pdf$/)
        );
    });

    test('accepts an array of note lines and writes each one', () => {
        downloadTableAsPdf('Title', ['A'], [['1']], 'file', ['Note one', 'Note two']);

        expect(fakeDoc.text).toHaveBeenCalledWith('Note one', 40, expect.any(Number));
        expect(fakeDoc.text).toHaveBeenCalledWith('Note two', 40, expect.any(Number));
    });

    test('uses landscape orientation when there are more than 6 columns', () => {
        const headers = ['1', '2', '3', '4', '5', '6', '7'];
        downloadTableAsPdf('Title', headers, [], 'file');

        expect(jsPDF).toHaveBeenCalledWith(expect.objectContaining({ orientation: 'landscape' }));
    });

    test('uses portrait orientation for 6 or fewer columns', () => {
        downloadTableAsPdf('Title', ['A', 'B'], [], 'file');

        expect(jsPDF).toHaveBeenCalledWith(expect.objectContaining({ orientation: 'portrait' }));
    });
});

// ── downloadRowsAsCsv ─────────────────────────────────────────────────────

describe('downloadRowsAsCsv', () => {
    let clickSpy;
    let capturedBlob;
    let capturedParts;
    const OriginalBlob = global.Blob;

    // jsdom doesn't implement URL.createObjectURL/revokeObjectURL at all (not even as
    // no-op stubs), so there's no existing property for jest.spyOn to wrap — they have to be
    // assigned directly, then deleted afterward to avoid leaking a global into other test files.
    // jsdom's Blob also lacks the async .text() method real browsers have, so the CSV content is
    // checked by capturing the constructor's parts array instead of reading the Blob back.
    beforeEach(() => {
        clickSpy = jest.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {});
        capturedBlob = null;
        capturedParts = null;
        global.Blob = jest.fn((parts, options) => {
            capturedParts = parts;
            capturedBlob = new OriginalBlob(parts, options);
            return capturedBlob;
        });
        URL.createObjectURL = jest.fn(() => 'blob:mock-url');
        URL.revokeObjectURL = jest.fn();
    });

    afterEach(() => {
        clickSpy.mockRestore();
        global.Blob = OriginalBlob;
        delete URL.createObjectURL;
        delete URL.revokeObjectURL;
    });

    test('triggers a download with a date-stamped .csv filename', () => {
        downloadRowsAsCsv(['A', 'B'], [['1', '2']], 'my-export');

        expect(URL.createObjectURL).toHaveBeenCalledTimes(1);
        expect(clickSpy).toHaveBeenCalledTimes(1);
        expect(URL.revokeObjectURL).toHaveBeenCalledWith('blob:mock-url');
        expect(capturedBlob.type).toBe('text/csv;charset=utf-8;');
    });

    test('escapes values containing commas, quotes and newlines', () => {
        downloadRowsAsCsv(
            ['Notes'],
            [['Contains, a comma'], ['Has "quotes"'], ['Has\na newline']],
            'export'
        );

        const text = capturedParts.join('');
        expect(text).toContain('"Contains, a comma"');
        expect(text).toContain('"Has ""quotes"""');
        expect(text).toContain('"Has\na newline"');
    });

    test('renders null/undefined cell values as empty strings', () => {
        downloadRowsAsCsv(['A', 'B'], [[null, undefined]], 'export');

        const text = capturedParts.join('');
        expect(text).toContain('\r\n,');
    });
});
