import axios from 'axios';
import { redirectTo } from '../navigation';

const api = axios.create({
  baseURL: import.meta.env.VITE_API_URL || '/api',
  headers: { 'Content-Type': 'application/json' },
  // Axios's default array serialization is "key[]=a&key[]=b" (bracket/indexed notation), which
  // Spring's @RequestParam List<T> binding does not recognize — it only matches the exact param
  // name, so a bracketed key silently fails to bind (no error, filter just never applies). This
  // affected every array-valued filter param already in this app (e.g. inventory-projection's
  // "cities", added before this was caught) wherever more than a single value was selected.
  // {indexes: null} serializes arrays as repeated plain "key=a&key=b" instead, which is what
  // Spring actually binds a List<T> @RequestParam from.
  paramsSerializer: { indexes: null },
});

// Auth is via the Authorization header, populated from the token in the login response body.
// Frontend and backend are separate origins (different Cloud Run services), so a cookie-based
// approach doesn't work here: a SameSite=Lax cookie is never sent on a cross-origin XHR/fetch,
// only a top-level GET navigation — there used to be a cookie set alongside this for
// "defence-in-depth," but it was dead code in this deployment topology, so it was removed.
api.interceptors.request.use((config) => {
  const token = localStorage.getItem('token');
  if (token) config.headers.Authorization = `Bearer ${token}`;
  return config;
});

api.interceptors.response.use(
  (response) => response,
  (error) => {
    const status = error.response?.status;
    // A 401 from /auth/login itself means "wrong credentials", not "session expired" —
    // redirecting here would hard-reload the login page and wipe out the error message
    // the Login component is about to render before the user ever sees it.
    const isLoginAttempt = error.config?.url?.includes('/auth/login');
    if (status === 401 && !isLoginAttempt) {
      localStorage.removeItem('token');
      localStorage.removeItem('user');
      redirectTo('/login');
    }
    return Promise.reject(error);
  }
);

// ── Auth ───────────────────────────────────────────────────────────────
export const login    = (credentials) => api.post('/auth/login', credentials);
// Takes the token explicitly rather than relying on the request interceptor to pick it up from
// localStorage — AuthContext.logout() clears localStorage before firing this call (for instant
// UI feedback), so by the time the interceptor would read it, it's already gone.
export const logout   = (token) =>
  api.post('/auth/logout', {}, token ? { headers: { Authorization: `Bearer ${token}` } } : {});

// ── Medicine stock — user ───────────────────────────────────────────────
export const getAvailableMedicineStock = () => api.get('/medicine-stock/available');

// ── Medicine stock — admin ──────────────────────────────────────────────
export const getAdminMedicineStock = ()     => api.get('/medicine-stock');
export const adjustMedicineStock   = (data) => api.post('/medicine-stock/adjust', data);
// Admin "Add User Dispatches" — the same available-stock shape a user sees for themselves,
// fetched for a selected target user instead of the authenticated caller.
export const getAvailableMedicineStockForUser = (userId) => api.get(`/medicine-stock/available/${userId}`);

// ── Medicines ──────────────────────────────────────────────────────────
export const getMedicines    = ()     => api.get('/medicines');
export const createMedicine  = (data) => api.post('/medicines', data);
export const updateMedicine  = (id, data) => api.put(`/medicines/${id}`, data);

// ── Pharma companies ───────────────────────────────────────────────────
export const getPharmaCompanies    = ()     => api.get('/medicines/companies');
export const createPharmaCompany   = (data) => api.post('/medicines/companies', data);

// ── Transactions ───────────────────────────────────────────────────────
export const submitTransaction = ({ medicineId, quantity, notes, screenshotFiles, pricePerUnit, medicineStockType, submittedDate, idempotencyKey, paymentStatus }) => {
  const form = new FormData();
  form.append('medicineId', String(medicineId));
  form.append('quantity',   String(quantity));
  form.append('notes',      notes);
  (screenshotFiles || []).forEach((file) => form.append('screenshots', file));
  if (pricePerUnit != null) form.append('pricePerUnit', String(pricePerUnit));
  if (medicineStockType) form.append('medicineStockType', medicineStockType);
  if (submittedDate) form.append('submittedDate', submittedDate);
  if (idempotencyKey) form.append('idempotencyKey', idempotencyKey);
  if (paymentStatus) form.append('paymentStatus', paymentStatus);
  return api.post('/transactions', form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
};

/**
 * Admin "Add User Dispatches" — submits a dispatch on behalf of a selected registered user
 * rather than the authenticated caller. Same shape/semantics as submitTransaction (deducts
 * from the target user's own stock, created PENDING, needs approval same as any user
 * submission) — just routed to the admin-only endpoint with the target userId attached.
 */
export const submitTransactionForUser = (userId, { medicineId, quantity, notes, screenshotFiles, pricePerUnit, medicineStockType, submittedDate, idempotencyKey, paymentStatus }) => {
  const form = new FormData();
  form.append('userId',     String(userId));
  form.append('medicineId', String(medicineId));
  form.append('quantity',   String(quantity));
  form.append('notes',      notes);
  (screenshotFiles || []).forEach((file) => form.append('screenshots', file));
  if (pricePerUnit != null) form.append('pricePerUnit', String(pricePerUnit));
  if (medicineStockType) form.append('medicineStockType', medicineStockType);
  if (submittedDate) form.append('submittedDate', submittedDate);
  if (idempotencyKey) form.append('idempotencyKey', idempotencyKey);
  if (paymentStatus) form.append('paymentStatus', paymentStatus);
  return api.post('/transactions/admin', form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
};

export const getMyTransactions  = (page = 0, size = 20, status = 'ALL', medicineId, notes) =>
  api.get('/transactions/my', { params: { page, size, status, medicineId, notes } }); // medicineId may be an array — axios repeats the key
export const getAllTransactions  = (page = 0, size = 20, status = 'ALL') => api.get('/transactions',     { params: { page, size, status } });
export const approveTransaction  = (id, data)  => api.post(`/transactions/${id}/approve`, data);

/**
 * Approves or rejects several PENDING dispatch records in one call (Review Adjustments'
 * "Approve Selected" / "Reject Selected" — the only way to decide a dispatch now that the
 * per-card buttons are gone, even a single one). `approved` applies to the whole batch.
 * `items` is `[{ id, newPrice? }, ...]` — per-item price override mirrors the same optional
 * field the single-approve flow already sends, and is ignored server-side when `approved` is
 * false. Always resolves 200; check each result's `success`/`error` field rather than relying
 * on the HTTP status for per-item outcome, since one bad item (e.g. already acted on by another
 * admin) must not fail the whole batch.
 */
export const approveTransactionsBulk = (items, approved = true) =>
  api.post('/transactions/approve-bulk', { items, approved });

/**
 * Fetch a page of transaction history for a date range. Filters are applied server-side
 * (against the full matching set, not just whatever page happens to be loaded), so passing
 * username/medicineId/notes here is safe to combine with pagination.
 * @param {string} from       ISO date string YYYY-MM-DD (inclusive)
 * @param {string} to         ISO date string YYYY-MM-DD (inclusive)
 * @param {string|string[]} status     'ALL', or one or more of APPROVED | REJECTED (default ALL)
 * @param {number} page       zero-based page number (default 0)
 * @param {number} size       page size (default 10)
 * @param {string[]} [username]   zero or more exact submittedBy username filters — axios repeats
 *                                the query param per array entry, which Spring binds to a List
 * @param {number[]} [medicineId] zero or more exact medicine filters
 * @param {string} [notes]      optional case-insensitive notes substring filter
 * @param {string[]} [medicineStockType] zero or more of REGULAR_MEDICINE_STOCK/ADMIN_MEDICINE_STOCK
 * @param {string[]} [paymentStatus] zero or more of PAID/UNPAID/PARTIAL_PAYMENT
 */
export const getTransactionHistory = (from, to, status = 'ALL', page = 0, size = 10, username, medicineId, notes, medicineStockType, paymentStatus) =>
  api.get('/transactions/history', { params: { from, to, status, page, size, username, medicineId, notes, medicineStockType, paymentStatus } });

export const deleteTransaction  = (id)      => api.delete(`/transactions/${id}`);
export const deleteMyTransaction = (id)     => api.delete(`/transactions/my/${id}`);

/**
 * Admin edit of a past dispatch record. `notes` is always required — it's the audit trail
 * for a quantity/stock-type correction, since there's no separate adjustment-ledger entry
 * recorded for it. `quantity`/`medicineStockType`/`pricePerUnit`/`submittedDate`/`paymentStatus`/
 * `userId`/`medicineId` are all optional (omit to leave unchanged); `screenshotFiles`, if
 * provided non-empty, replaces the existing screenshot set entirely. Unlike quantity/stock type,
 * `paymentStatus` can be changed regardless of the record's APPROVED/REJECTED status — payment
 * is often settled afterward.
 */
export const updateTransaction  = (id, { notes, quantity, medicineStockType, pricePerUnit, submittedDate, screenshotFiles, paymentStatus, userId, medicineId }) => {
  const form = new FormData();
  form.append('notes', notes);
  if (quantity != null) form.append('quantity', String(quantity));
  if (medicineStockType) form.append('medicineStockType', medicineStockType);
  if (pricePerUnit != null) form.append('pricePerUnit', String(pricePerUnit));
  if (submittedDate) form.append('submittedDate', submittedDate);
  (screenshotFiles || []).forEach((file) => form.append('screenshots', file));
  if (paymentStatus) form.append('paymentStatus', paymentStatus);
  if (userId != null) form.append('userId', String(userId));
  if (medicineId != null) form.append('medicineId', String(medicineId));
  return api.patch(`/transactions/${id}`, form, {
    headers: { 'Content-Type': 'multipart/form-data' },
  });
};

// ── Users ──────────────────────────────────────────────────────────────
export const getUsers            = ()           => api.get('/users');
export const createUser          = (data)       => api.post('/users', data);
export const toggleUser          = (id)         => api.post(`/users/${id}/toggle`);
export const deleteUser          = (id)         => api.delete(`/users/${id}`);
export const adminChangePassword = (id, data)   => api.put(`/users/${id}/password`, data);
export const updateUserLocation  = (id, location) => api.put(`/users/${id}/location`, { location });

// ── Medicine stock adjustments (admin) ──────────────────────────────────
export const getMedicineStockAdjustments    = (from, to) =>
    api.get('/medicine-stock/adjustments', { params: { from, to } });
export const deleteMedicineStockAdjustment  = (id) =>
    api.delete(`/medicine-stock/adjustments/${id}`);

/**
 * Admin edit of a past medicine stock adjustment record — correcting one in place rather than
 * deleting and re-creating it. `note` is always required (the only audit trail for the change).
 * `quantity`/`adjustmentType`/`medicineStockType`/`adjustmentDate` are optional — omit to leave
 * unchanged.
 */
export const updateMedicineStockAdjustment  = (id, { note, quantity, adjustmentType, medicineStockType, adjustmentDate }) =>
    api.patch(`/medicine-stock/adjustments/${id}`, { note, quantity, adjustmentType, medicineStockType, adjustmentDate });

// ── Audit trail (admin) ──────────────────────────────────────────────────
export const getAuditLogs = (from, to) =>
    api.get('/audit-logs', { params: { from, to } });

// ── Reports ────────────────────────────────────────────────────────────
export const getReportMedicineStockByUser    = ()      => api.get('/reports/medicine-stock-by-user');
export const getReportMedicineStockValuation = (date = null) =>
    api.get('/reports/medicine-stock-valuation', date ? { params: { date } } : {});
export const getReportTodaySales         = (from, to, username, medicineId) =>
    api.get('/reports/today-sales', { params: { from, to, username, medicineId } });

/**
 * Fetch the daily report.
 * @param {string|null} date  ISO date string YYYY-MM-DD, or null for today
 */
export const getReportDaily = (date) =>
  api.get('/reports/daily', date ? { params: { date } } : {});

export const getReportSalesGraph = (period, from, to, medicineStockType) =>
  api.get('/reports/sales-graph', { params: { period, from, to, medicineStockType } });

export const getReportInventoryProjection = (weeksAhead, cities) =>
  api.get('/reports/inventory-projection', { params: { weeksAhead, cities } });

export const getReportStockRunway = (city, oralStock, oralUnit, oralRefMg, vialStock, vialRefMl) =>
  api.get('/reports/stock-runway', { params: { city, oralStock, oralUnit, oralRefMg, vialStock, vialRefMl } });

// ── Telemetry ──────────────────────────────────────────────────────────
export const postTelemetryEvent = (eventName, page, properties = {}) =>
  api.post('/telemetry', { eventName, page, properties });

export default api;

// ── Low-stock alerts (admin) ─────────────────────────────────────────────
export const getStockAlerts = () => api.get('/stock-alerts');
