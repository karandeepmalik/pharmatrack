import React from 'react';
import { render, screen, waitFor, within, fireEvent } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import AdminEditDispatch from '../../../pages/admin/AdminEditDispatch';
import * as api from '../../../api/api';
import { downloadRowsAsCsv } from '../../../exportUtils';

jest.mock('../../../api/api');
jest.mock('../../../exportUtils', () => ({ downloadRowsAsCsv: jest.fn() }));

const makeTx = (overrides = {}) => ({
  id: 1,
  submittedByUsername: 'john.doe',
  medicineName: 'Shield FX Vial 10 ml',
  medicineType: 'VIAL',
  specification: 10,
  quantity: 5,
  status: 'APPROVED',
  notes: 'Clinic B dispatch today',
  submittedAt: '2026-05-01T10:00:00',
  medicineStockType: 'REGULAR_MEDICINE_STOCK',
  screenshots: [],
  ...overrides,
});

// Wrap a list into the paginated response shape /transactions/history actually returns
// (PagedResponse<TransactionResponse>, not a bare array) — a prior regression shipped
// because this file's mocks used the old bare-array shape while the real endpoint had
// already changed, so the mismatch was invisible to this test suite.
const mkPage = (items) => ({ data: { content: items, last: true, totalElements: items.length } });

const renderPage = () =>
  render(
    <MemoryRouter>
      <AdminEditDispatch />
    </MemoryRouter>
  );

beforeEach(() => {
  jest.clearAllMocks();
  api.getUsers.mockResolvedValue({ data: [] });
  api.getMedicines.mockResolvedValue({ data: [] });
});

// ── Render ──────────────────────────────────────────────────────────────

describe('AdminEditDispatch — render', () => {
  test('shows page heading', () => {
    renderPage();
    expect(
      screen.getByRole('heading', { name: /modify or delete a medicine dispatch record/i })
    ).toBeInTheDocument();
  });

  test('has Back link to admin dashboard', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /back/i })).toHaveAttribute('href', '/admin/dashboard');
  });

  test('shows From Date and To Date inputs', () => {
    renderPage();
    expect(screen.getByLabelText(/from date/i)).toBeInTheDocument();
    expect(screen.getByLabelText(/to date/i)).toBeInTheDocument();
  });

  test('shows Search button initially enabled', () => {
    renderPage();
    expect(screen.getByRole('button', { name: /search/i })).not.toBeDisabled();
  });
});

// ── Search ──────────────────────────────────────────────────────────────

describe('AdminEditDispatch — search', () => {
  test('calls getTransactionHistory with ALL status after clicking Search', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(api.getTransactionHistory).toHaveBeenCalledWith(
        expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/),
        expect.stringMatching(/^\d{4}-\d{2}-\d{2}$/),
        'ALL',
        expect.any(Number),
        expect.any(Number),
        undefined,
        undefined,
        undefined,
        undefined,
        undefined
      )
    );
  });

  test('shows empty state when no records found', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByText(/no dispatch records found/i)).toBeInTheDocument()
    );
  });

  test('shows results table with rows when records returned', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => screen.getByRole('table'));
    expect(screen.getByText('john.doe')).toBeInTheDocument();
    expect(screen.getByText('Shield FX Vial 10 ml')).toBeInTheDocument();
  });

  test('shows error alert when search fails', async () => {
    api.getTransactionHistory.mockRejectedValue(new Error('Network error'));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByRole('alert')).toHaveTextContent(/failed to load records/i)
    );
  });

  test('does not crash and shows empty state when API returns a malformed (non-paginated) response', async () => {
    // Regression guard: if a future backend change alters the response shape again,
    // this must degrade to the empty state rather than crashing the page silently.
    api.getTransactionHistory.mockResolvedValue({ data: null });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByText(/no dispatch records found/i)).toBeInTheDocument()
    );
  });
});

// ── Filters ──────────────────────────────────────────────────────────────

describe('AdminEditDispatch — filters', () => {
  const users = [
    { id: 2, username: 'john.doe', fullName: 'John Doe', role: 'USER' },
    { id: 3, username: 'jane.smith', fullName: 'Jane Smith', role: 'USER' },
  ];
  const medicines = [
    { id: 1, type: 'VIAL', specification: 10 },
    { id: 2, type: 'TABLET', specification: 25 },
  ];

  // Opens a MultiSelectDropdown (by its toggle button's data-testid, e.g. "user-filter-toggle")
  // and clicks the checkbox matching optionName within its panel (found by the dropdown's
  // `label` prop, which is also its listbox's aria-label).
  const pickFilterOption = async (toggleTestId, panelName, optionName) => {
    await userEvent.click(screen.getByTestId(toggleTestId));
    const panel = screen.getByRole('listbox', { name: panelName });
    await userEvent.click(within(panel).getByRole('checkbox', { name: optionName }));
  };

  test('renders User, Medicine Spec, Stock Type, Payment Status and Search Notes filter controls', async () => {
    api.getUsers.mockResolvedValue({ data: users });
    api.getMedicines.mockResolvedValue({ data: medicines });
    renderPage();

    await waitFor(() => expect(screen.getByTestId('user-filter-toggle')).toBeInTheDocument());
    expect(screen.getByTestId('medicine-filter-toggle')).toBeInTheDocument();
    expect(screen.getByTestId('stock-type-filter-toggle')).toBeInTheDocument();
    expect(screen.getByTestId('payment-status-filter-toggle')).toBeInTheDocument();
    expect(screen.getByLabelText(/search notes/i)).toBeInTheDocument();
  });

  test('Payment Status filter offers All, Paid, Unpaid and Partial Payment and defaults to All', async () => {
    renderPage();
    await waitFor(() => screen.getByTestId('payment-status-filter-toggle'));
    expect(screen.getByTestId('payment-status-filter-toggle')).toHaveTextContent('All');
    await userEvent.click(screen.getByTestId('payment-status-filter-toggle'));
    const panel = screen.getByRole('listbox', { name: 'Payment Status' });
    expect(within(panel).getByRole('checkbox', { name: /^all$/i })).toBeInTheDocument();
    expect(within(panel).getByRole('checkbox', { name: /^paid$/i })).toBeInTheDocument();
    expect(within(panel).getByRole('checkbox', { name: /^unpaid$/i })).toBeInTheDocument();
    expect(within(panel).getByRole('checkbox', { name: /partial payment/i })).toBeInTheDocument();
  });

  test('leaving Payment Status at All omits the paymentStatus param (undefined)', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(api.getTransactionHistory).toHaveBeenCalledWith(
        expect.any(String), expect.any(String), 'ALL', 0, 1000,
        undefined, undefined, undefined, undefined, undefined
      )
    );
  });

  test('changing Payment Status after a search hides the table until Search is pressed again', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();
    await waitFor(() => screen.getByTestId('payment-status-filter-toggle'));
    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await pickFilterOption('payment-status-filter-toggle', 'Payment Status', /^paid$/i);

    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });

  test('excludes admin accounts from the User filter', async () => {
    api.getUsers.mockResolvedValue({
      data: [...users, { id: 1, username: 'admin', fullName: 'Admin User', role: 'ADMIN' }],
    });
    renderPage();

    await waitFor(() => expect(screen.getByTestId('user-filter-toggle')).toBeInTheDocument());
    await userEvent.click(screen.getByTestId('user-filter-toggle'));
    const panel = screen.getByRole('listbox', { name: 'User' });
    expect(within(panel).queryByRole('checkbox', { name: 'Admin User (admin)' })).not.toBeInTheDocument();
    expect(within(panel).getByRole('checkbox', { name: 'John Doe (john.doe)' })).toBeInTheDocument();
  });

  test('passes user, medicine, stock type, payment status and notes filters to getTransactionHistory on Search', async () => {
    api.getUsers.mockResolvedValue({ data: users });
    api.getMedicines.mockResolvedValue({ data: medicines });
    api.getTransactionHistory.mockResolvedValue(mkPage([]));
    renderPage();

    await waitFor(() => screen.getByTestId('user-filter-toggle'));
    await pickFilterOption('user-filter-toggle', 'User', /john doe \(john\.doe\)/i);
    await pickFilterOption('medicine-filter-toggle', 'Medicine Spec', /tablet 25 mg/i);
    await pickFilterOption('stock-type-filter-toggle', 'Stock Type', /^admin medicine stock$/i);
    await pickFilterOption('payment-status-filter-toggle', 'Payment Status', /^unpaid$/i);
    await userEvent.type(screen.getByLabelText(/search notes/i), 'clinic');
    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(api.getTransactionHistory).toHaveBeenCalledWith(
        expect.any(String), expect.any(String), 'ALL', 0, 1000,
        ['john.doe'], ['2'], 'clinic', ['ADMIN_MEDICINE_STOCK'], ['UNPAID']
      )
    );
  });

  test('changing a filter after a search hides the table until Search is pressed again', async () => {
    api.getUsers.mockResolvedValue({ data: users });
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await waitFor(() => screen.getByTestId('user-filter-toggle'));
    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await pickFilterOption('user-filter-toggle', 'User', /john doe \(john\.doe\)/i);

    expect(screen.queryByRole('table')).not.toBeInTheDocument();
  });
});

// ── Stock type column ──────────────────────────────────────────────────

describe('AdminEditDispatch — stock type column', () => {
  test('shows Regular Stock badge for a REGULAR_MEDICINE_STOCK dispatch', async () => {
    api.getTransactionHistory.mockResolvedValue(
      mkPage([makeTx({ medicineStockType: 'REGULAR_MEDICINE_STOCK' })])
    );
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByText('Regular Stock')).toBeInTheDocument()
    );
  });

  test('shows Admin Stock badge for an ADMIN_MEDICINE_STOCK dispatch', async () => {
    api.getTransactionHistory.mockResolvedValue(
      mkPage([makeTx({ medicineStockType: 'ADMIN_MEDICINE_STOCK' })])
    );
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByText('Admin Stock')).toBeInTheDocument()
    );
  });

  test('renders the Stock Type column header', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByRole('columnheader', { name: /stock type/i })).toBeInTheDocument()
    );
  });
});

// ── Payment status column ───────────────────────────────────────────────

describe('AdminEditDispatch — payment status column', () => {
  test('renders the Payment Status column header', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByRole('columnheader', { name: /payment status/i })).toBeInTheDocument()
    );
  });

  test('shows Paid badge for a PAID dispatch', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ paymentStatus: 'PAID' })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => expect(within(screen.getByRole('table')).getByText('Paid')).toBeInTheDocument());
  });

  test('shows Unpaid badge for an UNPAID dispatch', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ paymentStatus: 'UNPAID' })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => expect(within(screen.getByRole('table')).getByText('Unpaid')).toBeInTheDocument());
  });

  test('shows Partial Payment badge for a PARTIAL_PAYMENT dispatch', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ paymentStatus: 'PARTIAL_PAYMENT' })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => expect(within(screen.getByRole('table')).getByText('Partial Payment')).toBeInTheDocument());
  });

  test('clicking Edit shows a payment status select prefilled with the current value', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ paymentStatus: 'UNPAID' })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));
    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByRole('combobox', { name: /edit payment status/i })).toHaveValue('UNPAID');
  });

  test('changing payment status on an already-APPROVED record still saves it', async () => {
    api.getTransactionHistory.mockResolvedValue(
      mkPage([makeTx({ status: 'APPROVED', paymentStatus: 'UNPAID' })])
    );
    api.updateTransaction.mockResolvedValue({
      data: makeTx({ status: 'APPROVED', paymentStatus: 'PAID' }),
    });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));
    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    await userEvent.selectOptions(screen.getByRole('combobox', { name: /edit payment status/i }), 'PAID');
    const textarea = screen.getByRole('textbox', { name: /edit notes/i });
    await userEvent.clear(textarea);
    await userEvent.type(textarea, 'Payment settled after approval');
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, expect.objectContaining({
        paymentStatus: 'PAID',
      }))
    );
  });
});

// ── Price/Unit column ───────────────────────────────────────────────────

describe('AdminEditDispatch — price/unit column', () => {
  test('renders the Price/Unit column header', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByRole('columnheader', { name: /price\/unit/i })).toBeInTheDocument()
    );
  });

  test('shows the transaction pricePerUnit when set', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ pricePerUnit: 4500, price: 4000 })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => expect(screen.getByText('Rs 4,500')).toBeInTheDocument());
  });

  test('falls back to the medicine catalogue price when pricePerUnit is not set', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ pricePerUnit: null, price: 4000 })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => expect(screen.getByText('Rs 4,000')).toBeInTheDocument());
  });
});

// ── Screenshot column ──────────────────────────────────────────────────

describe('AdminEditDispatch — screenshot column', () => {
  test('shows "No screenshot" for a dispatch with no screenshots', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ screenshots: [] })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByText(/no screenshot/i)).toBeInTheDocument()
    );
  });

  test('shows a viewable thumbnail button for a dispatch with a screenshot', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({
      id: 5,
      screenshots: [{ data: 'ZmFrZQ==', mimeType: 'image/png' }],
    })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByRole('button', { name: /view payment screenshot 1 of 1 for transaction #5/i })).toBeInTheDocument()
    );
  });

  test('renders the Screenshot column header', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() =>
      expect(screen.getByRole('columnheader', { name: /screenshot/i })).toBeInTheDocument()
    );
  });
});

// ── Status column (removed) ────────────────────────────────────────────────

describe('AdminEditDispatch — status column', () => {
  test('does not render a Status column', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ status: 'APPROVED' })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => screen.getByRole('table'));
    expect(screen.queryByRole('columnheader', { name: /^status$/i })).not.toBeInTheDocument();
    expect(screen.queryByText('APPROVED')).not.toBeInTheDocument();
  });
});

// ── Edit dispatch record ──────────────────────────────────────────────────

describe('AdminEditDispatch — edit', () => {
  test('clicking Edit shows notes textarea with current notes', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByRole('textbox', { name: /edit notes/i })).toHaveValue('Clinic B dispatch today');
  });

  test('clicking Edit shows quantity and stock type editable with current values', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ quantity: 5, medicineStockType: 'REGULAR_MEDICINE_STOCK' })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByRole('spinbutton', { name: /edit quantity/i })).toHaveValue(5);
    expect(screen.getByRole('combobox', { name: /edit stock type/i })).toHaveValue('REGULAR_MEDICINE_STOCK');
    expect(screen.getByLabelText(/replace screenshots/i)).toBeInTheDocument();
  });

  test('clicking Edit shows price per unit editable, prefilled from pricePerUnit', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ pricePerUnit: 4500 })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByRole('spinbutton', { name: /edit price per unit/i })).toHaveValue(4500);
  });

  test('clicking Edit leaves price per unit blank when the record has no override', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ pricePerUnit: null, price: 4000 })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByRole('spinbutton', { name: /edit price per unit/i })).toHaveValue(null);
  });

  test('editing price per unit sends the new value', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ pricePerUnit: null, price: 4000 })]));
    api.updateTransaction.mockResolvedValue({ data: makeTx({ pricePerUnit: 4200 }) });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    const priceInput = screen.getByRole('spinbutton', { name: /edit price per unit/i });
    await userEvent.type(priceInput, '4200');
    const textarea = screen.getByRole('textbox', { name: /edit notes/i });
    await userEvent.clear(textarea);
    await userEvent.type(textarea, 'Correcting the recorded price for this dispatch');
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, {
        notes: 'Correcting the recorded price for this dispatch',
        quantity: '5',
        medicineStockType: 'REGULAR_MEDICINE_STOCK',
        pricePerUnit: '4200',
        submittedDate: '2026-05-01',
        screenshotFiles: [],
        paymentStatus: 'PAID',
        userId: null,
        medicineId: null,
      })
    );
  });

  test('clicking Edit shows the dispatch date editable, prefilled from submittedAt', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ submittedAt: '2026-05-01T10:00:00' })]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByLabelText(/edit dispatch date/i)).toHaveValue('2026-05-01');
  });

  test('editing the dispatch date sends the new value as submittedDate', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ submittedAt: '2026-05-01T10:00:00' })]));
    api.updateTransaction.mockResolvedValue({ data: makeTx({ submittedAt: '2026-04-20T00:00:00' }) });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    const dateInput = screen.getByLabelText(/edit dispatch date/i);
    await userEvent.clear(dateInput);
    await userEvent.type(dateInput, '2026-04-20');
    const textarea = screen.getByRole('textbox', { name: /edit notes/i });
    await userEvent.clear(textarea);
    await userEvent.type(textarea, 'Correcting the dispatch date for this record');
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, {
        notes: 'Correcting the dispatch date for this record',
        quantity: '5',
        medicineStockType: 'REGULAR_MEDICINE_STOCK',
        pricePerUnit: null,
        submittedDate: '2026-04-20',
        screenshotFiles: [],
        paymentStatus: 'PAID',
        userId: null,
        medicineId: null,
      })
    );
  });

  test('clicking Cancel hides the edit form and restores original notes', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    await userEvent.click(screen.getByRole('button', { name: /cancel/i }));

    expect(screen.queryByRole('textbox', { name: /edit notes/i })).not.toBeInTheDocument();
    expect(screen.getByText('Clinic B dispatch today')).toBeInTheDocument();
  });

  test('saving notes-only edit calls updateTransaction and updates row', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    api.updateTransaction.mockResolvedValue({
      data: { ...makeTx(), notes: 'Updated note here today' },
    });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    const textarea = screen.getByRole('textbox', { name: /edit notes/i });
    await userEvent.clear(textarea);
    await userEvent.type(textarea, 'Updated note here today');
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, {
        notes: 'Updated note here today',
        quantity: '5',
        medicineStockType: 'REGULAR_MEDICINE_STOCK',
        pricePerUnit: null,
        submittedDate: '2026-05-01',
        screenshotFiles: [],
        paymentStatus: 'PAID',
        userId: null,
        medicineId: null,
      })
    );
    await waitFor(() =>
      expect(screen.getByText('Updated note here today')).toBeInTheDocument()
    );
  });

  test('editing quantity and stock type sends the new values, including on an APPROVED record', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ status: 'APPROVED', quantity: 5 })]));
    api.updateTransaction.mockResolvedValue({
      data: makeTx({ status: 'APPROVED', quantity: 8, medicineStockType: 'ADMIN_MEDICINE_STOCK' }),
    });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    const qtyInput = screen.getByRole('spinbutton', { name: /edit quantity/i });
    await userEvent.clear(qtyInput);
    await userEvent.type(qtyInput, '8');
    await userEvent.selectOptions(screen.getByRole('combobox', { name: /edit stock type/i }), 'ADMIN_MEDICINE_STOCK');
    const textarea = screen.getByRole('textbox', { name: /edit notes/i });
    await userEvent.clear(textarea);
    await userEvent.type(textarea, 'Correcting quantity and stock type after review');
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, {
        notes: 'Correcting quantity and stock type after review',
        quantity: '8',
        medicineStockType: 'ADMIN_MEDICINE_STOCK',
        pricePerUnit: null,
        submittedDate: '2026-05-01',
        screenshotFiles: [],
        paymentStatus: 'PAID',
        userId: null,
        medicineId: null,
      })
    );
  });

  // ── Editing user and medicine ───────────────────────────────────────────

  const editUsers = [
    { id: 2, username: 'john.doe', fullName: 'John Doe', role: 'USER' },
    { id: 3, username: 'jane.smith', fullName: 'Jane Smith', role: 'USER' },
  ];
  const editMedicines = [
    { id: 1, name: 'Shield FX Vial 10 ml', type: 'VIAL', specification: 10 },
    { id: 2, name: 'Shield FX Tablet 25 mg', type: 'TABLET', specification: 25 },
  ];

  test('clicking Edit shows user and medicine editable with current values', async () => {
    api.getUsers.mockResolvedValue({ data: editUsers });
    api.getMedicines.mockResolvedValue({ data: editMedicines });
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ submittedById: 2, medicineId: 1 })]));
    renderPage();
    await waitFor(() => screen.getByTestId('user-filter-toggle'));

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));
    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByRole('combobox', { name: /edit user/i })).toHaveValue('2');
    expect(screen.getByRole('combobox', { name: /edit medicine/i })).toHaveValue('1');
  });

  test('editing user and medicine sends both new ids to the service', async () => {
    api.getUsers.mockResolvedValue({ data: editUsers });
    api.getMedicines.mockResolvedValue({ data: editMedicines });
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ submittedById: 2, medicineId: 1 })]));
    api.updateTransaction.mockResolvedValue({ data: makeTx({ submittedByUsername: 'jane.smith' }) });
    renderPage();
    await waitFor(() => screen.getByTestId('user-filter-toggle'));

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));
    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    await userEvent.selectOptions(screen.getByRole('combobox', { name: /edit user/i }), '3');
    await userEvent.selectOptions(screen.getByRole('combobox', { name: /edit medicine/i }), '2');
    const textarea = screen.getByRole('textbox', { name: /edit notes/i });
    await userEvent.clear(textarea);
    await userEvent.type(textarea, 'This was actually dispatched to jane for the tablet form');
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, expect.objectContaining({
        userId: 3,
        medicineId: 2,
      }))
    );
  });

  test('leaving user and medicine untouched sends their original ids unchanged', async () => {
    api.getUsers.mockResolvedValue({ data: editUsers });
    api.getMedicines.mockResolvedValue({ data: editMedicines });
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx({ submittedById: 2, medicineId: 1 })]));
    api.updateTransaction.mockResolvedValue({ data: makeTx() });
    renderPage();
    await waitFor(() => screen.getByTestId('user-filter-toggle'));

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));
    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, expect.objectContaining({
        userId: 2,
        medicineId: 1,
      }))
    );
  });

  test('shows an Add Screenshot button in edit mode instead of a bare native multi-select input', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    expect(screen.getByRole('button', { name: /add payment screenshot/i })).toBeInTheDocument();
    expect(screen.getByText(/leave empty to keep existing screenshot/i)).toBeInTheDocument();
  });

  test('attaching two replacement screenshots stages both files for save', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    api.updateTransaction.mockResolvedValue({ data: makeTx() });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));
    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    const file1 = new File(['a'], 'a.png', { type: 'image/png' });
    const file2 = new File(['b'], 'b.png', { type: 'image/png' });
    const readerMock = { readAsDataURL: jest.fn(), onloadend: null, result: 'data:image/png;base64,x' };
    jest.spyOn(global, 'FileReader').mockImplementation(() => readerMock);
    fireEvent.change(screen.getByLabelText(/replace screenshots/i), { target: { files: [file1, file2] } });
    readerMock.onloadend();
    await waitFor(() => expect(screen.getByText(/2 screenshots attached/i)).toBeInTheDocument());

    const textarea = screen.getByRole('textbox', { name: /edit notes/i });
    await userEvent.clear(textarea);
    await userEvent.type(textarea, 'Replacing with the correct pair of screenshots');
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(api.updateTransaction).toHaveBeenCalledWith(1, expect.objectContaining({
        screenshotFiles: [file1, file2],
      }))
    );
  });

  test('caps replacement screenshots at 8 in edit mode', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));
    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));

    const files = Array.from({ length: 9 }, (_, i) => new File([`${i}`], `f${i}.png`, { type: 'image/png' }));
    const readerMock = { readAsDataURL: jest.fn(), onloadend: null, result: 'data:image/png;base64,x' };
    jest.spyOn(global, 'FileReader').mockImplementation(() => readerMock);
    fireEvent.change(screen.getByLabelText(/replace screenshots/i), { target: { files } });
    readerMock.onloadend();

    await waitFor(() => expect(screen.getByText(/8 screenshots attached/i)).toBeInTheDocument());
    expect(screen.queryByRole('button', { name: /add.*screenshot/i })).not.toBeInTheDocument();
  });

  test('shows inline error when save fails', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    api.updateTransaction.mockRejectedValue({
      response: { data: { message: 'Note must be between 5 and 500 characters' } },
    });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^edit$/i }));
    await userEvent.click(screen.getByRole('button', { name: /save/i }));

    await waitFor(() =>
      expect(screen.getByRole('alert')).toHaveTextContent(/note must be between/i)
    );
  });
});

// ── Delete ──────────────────────────────────────────────────────────────

describe('AdminEditDispatch — delete', () => {
  test('clicking Delete shows confirmation buttons', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^delete$/i }));

    expect(screen.getByRole('button', { name: /confirm delete/i })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: /cancel/i })).toBeInTheDocument();
  });

  test('clicking Cancel on delete hides confirmation', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^delete$/i }));
    await userEvent.click(screen.getByRole('button', { name: /cancel/i }));

    expect(screen.queryByRole('button', { name: /confirm delete/i })).not.toBeInTheDocument();
  });

  test('confirming delete calls deleteTransaction and removes row', async () => {
    api.getTransactionHistory.mockResolvedValue(
      mkPage([makeTx({ id: 1 }), makeTx({ id: 2, submittedByUsername: 'jane.smith' })])
    );
    api.deleteTransaction.mockResolvedValue({});
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    const rows = screen.getAllByRole('row');
    const firstDataRow = rows[1];
    await userEvent.click(within(firstDataRow).getByRole('button', { name: /^delete$/i }));
    await userEvent.click(screen.getByRole('button', { name: /confirm delete/i }));

    await waitFor(() =>
      expect(api.deleteTransaction).toHaveBeenCalledWith(1)
    );
    await waitFor(() =>
      expect(screen.queryByText('john.doe')).not.toBeInTheDocument()
    );
    expect(screen.getByText('jane.smith')).toBeInTheDocument();
  });

  test('shows inline error when delete fails', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    api.deleteTransaction.mockRejectedValue({
      response: { data: { message: 'Failed to delete record.' } },
    });
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('table'));

    await userEvent.click(screen.getByRole('button', { name: /^delete$/i }));
    await userEvent.click(screen.getByRole('button', { name: /confirm delete/i }));

    await waitFor(() =>
      expect(screen.getByRole('alert')).toHaveTextContent(/failed to delete record/i)
    );
  });
});

// ── Download Excel ────────────────────────────────────────────────────────

describe('AdminEditDispatch — download excel', () => {
  test('shows Download Excel button once results are returned', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => expect(screen.getByRole('button', { name: /download excel/i })).toBeInTheDocument());
  });

  test('does not show Download Excel button when there are no results', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));

    await waitFor(() => expect(screen.getByText(/no dispatch records found/i)).toBeInTheDocument());
    expect(screen.queryByRole('button', { name: /download excel/i })).not.toBeInTheDocument();
  });

  test('clicking Download Excel exports the loaded dispatch records as CSV', async () => {
    api.getTransactionHistory.mockResolvedValue(mkPage([makeTx()]));
    renderPage();

    await userEvent.click(screen.getByRole('button', { name: /search/i }));
    await waitFor(() => screen.getByRole('button', { name: /download excel/i }));

    await userEvent.click(screen.getByRole('button', { name: /download excel/i }));

    expect(downloadRowsAsCsv).toHaveBeenCalledWith(
      ['Date', 'User', 'Medicine', 'Specification', 'Quantity', 'Stock Type', 'Payment Status', 'Price/Unit', 'Notes'],
      [expect.arrayContaining(['john.doe', 'Shield FX Vial 10 ml'])],
      'medicine-dispatch-records'
    );
  });
});
