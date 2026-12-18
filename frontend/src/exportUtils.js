import { jsPDF } from 'jspdf';
import autoTable from 'jspdf-autotable';
import { localDateStr } from './dateUtils';

const dateStamp = () => localDateStr();

/**
 * Downloads a plain-text report (the same string shown in the on-screen <pre> block) as a
 * paginated PDF. Uses a monospace font so the report's existing alignment (columns, indents)
 * survives unchanged rather than being re-derived.
 */
export function downloadTextReportAsPdf(title, content, filenameBase) {
    const doc = new jsPDF({ unit: 'pt', format: 'a4' });
    const marginX = 40;
    const marginTop = 56;
    const lineHeight = 13;
    const pageHeight = doc.internal.pageSize.getHeight();
    const maxLineWidth = doc.internal.pageSize.getWidth() - marginX * 2;

    doc.setFont('helvetica', 'bold');
    doc.setFontSize(14);
    doc.text(title, marginX, 36);

    doc.setFont('courier', 'normal');
    doc.setFontSize(9);

    let y = marginTop;
    (content || '').split('\n').forEach((line) => {
        const wrapped = doc.splitTextToSize(line.length ? line : ' ', maxLineWidth);
        wrapped.forEach((wrappedLine) => {
            if (y > pageHeight - 40) {
                doc.addPage();
                y = marginTop;
            }
            doc.text(wrappedLine, marginX, y);
            y += lineHeight;
        });
    });

    doc.save(`${filenameBase}-${dateStamp()}.pdf`);
}

/**
 * Downloads tabular data as a PDF with a title, optional note lines, and a grid table —
 * used for the chart-driven reports (sales trend, inventory projection, stock runway), whose
 * data is a set of rows/series rather than a single pre-rendered paragraph of text.
 */
export function downloadTableAsPdf(title, headers, rows, filenameBase, notes) {
    const orientation = headers.length > 6 ? 'landscape' : 'portrait';
    const doc = new jsPDF({ unit: 'pt', format: 'a4', orientation });

    doc.setFont('helvetica', 'bold');
    doc.setFontSize(14);
    doc.text(title, 40, 36);

    let startY = 50;
    if (notes) {
        doc.setFont('helvetica', 'normal');
        doc.setFontSize(9);
        (Array.isArray(notes) ? notes : [notes]).forEach((note) => {
            doc.text(note, 40, startY);
            startY += 12;
        });
        startY += 6;
    }

    autoTable(doc, {
        startY,
        head: [headers],
        body: rows,
        styles: { fontSize: 8 },
        headStyles: { fillColor: [59, 130, 246] },
    });

    doc.save(`${filenameBase}-${dateStamp()}.pdf`);
}

/**
 * Downloads tabular data as CSV, which Excel opens natively. Deliberately not using the
 * `xlsx` npm package — the version published to the npm registry (0.18.5) carries a known
 * high-severity prototype-pollution advisory, and SheetJS's patched builds aren't published
 * there, only on their own CDN. CSV needs no dependency at all and covers the same "open this
 * in Excel" need.
 */
export function downloadRowsAsCsv(headers, rows, filenameBase) {
    const escapeCell = (value) => {
        const str = value == null ? '' : String(value);
        return /[",\n]/.test(str) ? `"${str.replace(/"/g, '""')}"` : str;
    };
    const lines = [headers, ...rows].map((row) => row.map(escapeCell).join(','));
    // Leading BOM so Excel opens the file as UTF-8 instead of mangling non-ASCII characters.
    const blob = new Blob(['﻿' + lines.join('\r\n')], { type: 'text/csv;charset=utf-8;' });
    const url = URL.createObjectURL(blob);
    const link = document.createElement('a');
    link.href = url;
    link.download = `${filenameBase}-${dateStamp()}.csv`;
    document.body.appendChild(link);
    link.click();
    document.body.removeChild(link);
    URL.revokeObjectURL(url);
}
