import React from 'react';
import { render, screen, waitFor } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { MemoryRouter } from 'react-router-dom';
import AdminDashboard from '../../../pages/admin/AdminDashboard';
import { useAuth } from '../../../context/AuthContext';
import * as api from '../../../api/api';

jest.mock('../../../context/AuthContext');
jest.mock('../../../api/api');

const mockLogout = jest.fn();

const renderPage = (fullName = 'Admin User') => {
  useAuth.mockReturnValue({
    user: { username: 'admin', fullName, role: 'ADMIN' },
    logout: mockLogout,
  });
  return render(
    <MemoryRouter>
      <AdminDashboard />
    </MemoryRouter>
  );
};

beforeEach(() => {
  jest.clearAllMocks();
  api.getStockAlerts.mockResolvedValue({ data: [] });
});

// ── Render ────────────────────────────────────────────────────────────────

describe('AdminDashboard — render', () => {
  test('renders Admin Dashboard heading', () => {
    renderPage();
    expect(screen.getByRole('heading', { name: /admin dashboard/i })).toBeInTheDocument();
  });

  test('shows welcome message with user full name', () => {
    renderPage('Jane Smith');
    expect(screen.getByText(/welcome, jane smith/i)).toBeInTheDocument();
  });

  test('renders Sign Out button', () => {
    renderPage();
    expect(screen.getByRole('button', { name: /sign out/i })).toBeInTheDocument();
  });
});

// ── Navigation cards ──────────────────────────────────────────────────────

describe('AdminDashboard — navigation cards', () => {
  test('has link to approve transactions', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /review adjustments/i }))
      .toHaveAttribute('href', '/admin/transactions');
  });

  test('has link to view reports', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /view reports/i }))
      .toHaveAttribute('href', '/admin/reports');
  });

  test('has link to modify medicine stock', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /modify medicine stock/i }))
      .toHaveAttribute('href', '/admin/modify-medicine-stock');
  });

  test('has link to manage users', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /manage users/i }))
      .toHaveAttribute('href', '/admin/users');
  });

  test('has link to manage medicines', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /manage medicines/i }))
      .toHaveAttribute('href', '/admin/medicines');
  });

  test('has link to modify or delete dispatch records', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /modify or delete a medicine dispatch record/i }))
      .toHaveAttribute('href', '/admin/dispatch-records');
  });

  test('has link to medicine stock modifications history', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /medicine stock modifications history/i }))
      .toHaveAttribute('href', '/admin/medicine-stock-adjustments');
  });

  test('has link to add user dispatches', () => {
    renderPage();
    expect(screen.getByRole('link', { name: /add user dispatches/i }))
      .toHaveAttribute('href', '/admin/add-user-dispatch');
  });

  test('renders nav cards in the requested sequence', () => {
    renderPage();
    const hrefs = screen.getAllByRole('link').map(link => link.getAttribute('href'));

    expect(hrefs).toEqual([
      '/admin/add-user-dispatch',
      '/admin/transactions',
      '/admin/reports',
      '/admin/dispatch-records',
      '/admin/modify-medicine-stock',
      '/admin/medicine-stock-adjustments',
      '/admin/audit-trail',
      '/admin/users',
      '/admin/medicines',
    ]);
  });
});

// ── Sign out ──────────────────────────────────────────────────────────────

describe('AdminDashboard — sign out', () => {
  test('calls logout when Sign Out is clicked', async () => {
    renderPage();
    await userEvent.click(screen.getByRole('button', { name: /sign out/i }));
    expect(mockLogout).toHaveBeenCalledTimes(1);
  });
});


// ── Low-stock alert bell ──────────────────────────────────────────────────

const ALERTS = [
  {
    groupLabel: 'Vasu + Riona', medicineId: 3, medicineName: 'Shield FX', medicineType: 'TABLET',
    specification: 50, combinedQuantity: 2, threshold: 3,
    members: [{ username: 'Vasu', quantity: 1.5 }, { username: 'Riona', quantity: 0.5 }],
  },
  {
    groupLabel: 'Atif + Dhairya', medicineId: 1, medicineName: 'Shield FX', medicineType: 'VIAL',
    specification: 2, combinedQuantity: 5, threshold: 5,
    members: [{ username: 'Atif', quantity: 5 }, { username: 'Dhairya', quantity: 0 }],
  },
];

describe('AdminDashboard — low-stock alerts', () => {
  test('shows a count bubble and pops the alert list open on load', async () => {
    api.getStockAlerts.mockResolvedValue({ data: ALERTS });
    renderPage();

    expect(await screen.findByTestId('stock-alert-count')).toHaveTextContent('2');
    const popup = screen.getByRole('dialog', { name: /low stock alerts/i });
    expect(popup).toHaveTextContent('Vasu + Riona: Shield FX 50 mg (10 Tablets)');
    expect(popup).toHaveTextContent('2 left combined (alert at 3 or below)');
    expect(popup).toHaveTextContent('Vasu 1.5, Riona 0.5');
    expect(popup).toHaveTextContent('Atif + Dhairya: Shield FX 2 ml');
  });

  test('the popup can be closed and reopened from the bell', async () => {
    api.getStockAlerts.mockResolvedValue({ data: ALERTS });
    renderPage();
    await screen.findByRole('dialog', { name: /low stock alerts/i });

    await userEvent.click(screen.getByRole('button', { name: /close alerts/i }));
    expect(screen.queryByRole('dialog', { name: /low stock alerts/i })).not.toBeInTheDocument();

    await userEvent.click(screen.getByRole('button', { name: /2 low stock alerts/i }));
    expect(screen.getByRole('dialog', { name: /low stock alerts/i })).toBeInTheDocument();
  });

  test('with no alerts there is no bubble and nothing pops up', async () => {
    renderPage();
    expect(await screen.findByRole('button', { name: /no low stock alerts/i })).toBeInTheDocument();
    expect(screen.queryByTestId('stock-alert-count')).not.toBeInTheDocument();
    expect(screen.queryByRole('dialog')).not.toBeInTheDocument();
  });

  test('a failed alert fetch hides the bell but still renders the dashboard', async () => {
    api.getStockAlerts.mockRejectedValue(new Error('network'));
    renderPage();
    await waitFor(() => expect(api.getStockAlerts).toHaveBeenCalled());
    expect(screen.queryByRole('button', { name: /low stock alert/i })).not.toBeInTheDocument();
    expect(screen.getByRole('heading', { name: /admin dashboard/i })).toBeInTheDocument();
  });
});
