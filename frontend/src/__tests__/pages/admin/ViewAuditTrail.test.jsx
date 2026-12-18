import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import ViewAuditTrail from '../../../pages/admin/ViewAuditTrail';
import * as api from '../../../api/api';
import { downloadRowsAsCsv } from '../../../exportUtils';
import { localDateStr } from '../../../dateUtils';

jest.mock('../../../api/api');
jest.mock('../../../exportUtils', () => ({ downloadRowsAsCsv: jest.fn() }));

const LOG_UPDATE = {
    id: 1,
    entityType: 'MEDICINE_STOCK_ADJUSTMENT',
    entityId: 42,
    action: 'UPDATE',
    affectedUsername: 'vasu',
    medicineName: 'Shield FX Vial',
    specification: '10.0',
    medicineType: 'VIAL',
    performedByUsername: 'admin',
    performedAt: '18 Dec 2026, 10:00 AM',
    oldValue: 'quantity=3.0, type=REDUCE',
    newValue: 'quantity=4.0, type=REDUCE',
};

const LOG_CREATE = {
    id: 2,
    entityType: 'TRANSACTION',
    entityId: 7,
    action: 'CREATE',
    affectedUsername: 'riona',
    medicineName: 'FIP Shield Vial',
    specification: '10.0',
    performedByUsername: 'admin',
    performedAt: '17 Dec 2026, 09:00 AM',
    oldValue: null,
    newValue: 'quantity=2.0',
};

const renderPage = () =>
    render(<MemoryRouter><ViewAuditTrail /></MemoryRouter>);

beforeEach(() => {
    jest.clearAllMocks();
    api.getAuditLogs.mockResolvedValue({ data: [] });
});

describe('ViewAuditTrail — render', () => {
    test('renders page heading', () => {
        renderPage();
        expect(screen.getByRole('heading', { name: /audit trail/i })).toBeInTheDocument();
    });

    test('renders Back link to admin dashboard', () => {
        renderPage();
        expect(screen.getByRole('link', { name: /← back/i }))
            .toHaveAttribute('href', '/admin/dashboard');
    });

    test('renders from and to date inputs with defaults', () => {
        renderPage();
        expect(screen.getByLabelText(/from date/i)).toBeInTheDocument();
        expect(screen.getByLabelText(/to date/i)).toBeInTheDocument();
    });

    test('defaults "To" to today in local time, not the UTC date', () => {
        renderPage();
        expect(screen.getByLabelText(/to date/i)).toHaveValue(localDateStr());
    });

    test('does not show results before search', () => {
        renderPage();
        expect(screen.queryByRole('table')).not.toBeInTheDocument();
    });

    test('shows date validation error when from > to', async () => {
        renderPage();
        const fromInput = screen.getByLabelText(/from date/i);
        const toInput   = screen.getByLabelText(/to date/i);
        await userEvent.clear(fromInput);
        await userEvent.type(fromInput, '2026-12-10');
        await userEvent.clear(toInput);
        await userEvent.type(toInput, '2026-12-01');
        expect(screen.getByRole('alert')).toHaveTextContent(/"from" date must be before/i);
    });
});

describe('ViewAuditTrail — search', () => {
    test('calls getAuditLogs with the selected date range', async () => {
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));
        expect(api.getAuditLogs).toHaveBeenCalledTimes(1);
    });

    test('shows empty state when no logs are returned', async () => {
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));
        expect(await screen.findByText(/no audit log entries found/i)).toBeInTheDocument();
    });

    test('shows an error message when the request fails', async () => {
        api.getAuditLogs.mockRejectedValue(new Error('network error'));
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));
        expect(await screen.findByText(/failed to load audit trail/i)).toBeInTheDocument();
    });
});

describe('ViewAuditTrail — table content', () => {
    test('renders a row per audit log entry with key fields', async () => {
        api.getAuditLogs.mockResolvedValue({ data: [LOG_UPDATE, LOG_CREATE] });
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));

        expect(await screen.findByText('vasu')).toBeInTheDocument();
        expect(screen.getByText('riona')).toBeInTheDocument();
        expect(screen.getByText('quantity=3.0, type=REDUCE')).toBeInTheDocument();
        expect(screen.getByText('quantity=4.0, type=REDUCE')).toBeInTheDocument();
        expect(screen.getAllByText('admin')).toHaveLength(2);
        expect(screen.getByText('UPDATE')).toBeInTheDocument();
        expect(screen.getByText('CREATE')).toBeInTheDocument();
    });

    test('shows the medicine spec under the medicine name', async () => {
        const tabletEdit = {
            ...LOG_CREATE, id: 3, action: 'UPDATE', affectedUsername: 'karan',
            medicineName: 'Shield FX', medicineType: 'TABLET', specification: '50.0',
            oldValue: 'medicine=Shield FX 25 mg (10 Tablets)', newValue: 'medicine=Shield FX 50 mg (10 Tablets)',
        };
        api.getAuditLogs.mockResolvedValue({ data: [LOG_UPDATE, tabletEdit] });
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));

        const vialRow = (await screen.findByText('vasu')).closest('tr');
        expect(vialRow).toHaveTextContent('10 ml');
        const tabletRow = screen.getByText('karan').closest('tr');
        expect(tabletRow).toHaveTextContent('50 mg (10 Tablets)');
    });

    test('shows a dash for a null oldValue (CREATE entries)', async () => {
        api.getAuditLogs.mockResolvedValue({ data: [LOG_CREATE] });
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));

        await waitFor(() => expect(screen.getByRole('table')).toBeInTheDocument());
        const row = screen.getByText('riona').closest('tr');
        expect(row).toHaveTextContent('—');
    });
});

describe('ViewAuditTrail — negative stock alerts', () => {
    test('renders ALERT rows with their message', async () => {
        api.getAuditLogs.mockResolvedValue({ data: [{
            ...LOG_CREATE, id: 9, action: 'ALERT', affectedUsername: 'vasu',
            oldValue: null,
            newValue: "NEGATIVE STOCK: vasu's FIP Shield Vial 10 ml (REGULAR_MEDICINE_STOCK) is now -2 after a REDUCE adjustment (#5)",
        }] });
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));

        expect(await screen.findByText('ALERT')).toBeInTheDocument();
        expect(screen.getByText(/NEGATIVE STOCK: vasu's/)).toBeInTheDocument();
    });
});

describe('ViewAuditTrail — download excel', () => {
    test('exports the currently displayed rows', async () => {
        api.getAuditLogs.mockResolvedValue({ data: [LOG_UPDATE] });
        renderPage();
        await userEvent.click(screen.getByRole('button', { name: /search/i }));
        await screen.findByText('vasu');

        await userEvent.click(screen.getByRole('button', { name: /download excel/i }));
        expect(downloadRowsAsCsv).toHaveBeenCalledTimes(1);
        const [, rows, filename] = downloadRowsAsCsv.mock.calls[0];
        expect(filename).toBe('audit-trail');
        expect(rows[0]).toContain('vasu');
        expect(rows[0]).toContain('Shield FX Vial 10 ml');
    });
});
