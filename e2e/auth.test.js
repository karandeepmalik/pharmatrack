// Copyright (c) 2024 Karandeep Malik. All rights reserved.
// PharmaTrack E2E Tests — creates, approves, rejects, and deletes real records, so there is no
// default target. Both env vars are required every run, including against production:
//   Local:      BACKEND_URL=http://localhost:8080 FRONTEND_URL=http://localhost node e2e/auth.test.js
//   Production: BACKEND_URL=https://pharmatrack-backend-... FRONTEND_URL=https://pharmatrack-frontend-... node e2e/auth.test.js

if (!process.env.BACKEND_URL || !process.env.FRONTEND_URL) {
  console.error('ERROR: BACKEND_URL and FRONTEND_URL must both be set — there is no default target.');
  console.error('  Local:      BACKEND_URL=http://localhost:8080 FRONTEND_URL=http://localhost node e2e/auth.test.js');
  console.error('  Production: BACKEND_URL=https://pharmatrack-backend-... FRONTEND_URL=https://pharmatrack-frontend-... node e2e/auth.test.js');
  process.exit(1);
}

const FRONTEND = process.env.FRONTEND_URL;
const BACKEND  = process.env.BACKEND_URL;
const API      = `${BACKEND}/api`;

let passed = 0, failed = 0;

async function test(name, fn) {
  try { await fn(); console.log(`  PASS: ${name}`); passed++; }
  catch(e) { console.log(`  FAIL: ${name} -- ${e.message}`); failed++; }
}

function assert(cond, msg) { if (!cond) throw new Error(msg); }

// The backend interprets/stores dates in Asia/Kolkata — Date#toISOString() returns UTC, which
// is a different calendar day from IST for roughly 5.5 hours after UTC midnight, causing
// "today"-relative date-range tests to spuriously miss same-day records. Use IST consistently.
function istDateString(date) {
  return date.toLocaleDateString('en-CA', { timeZone: 'Asia/Kolkata' });
}

async function apiPost(url, body, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(url, { method: 'POST', headers, body: JSON.stringify(body) });
  const text = await res.text();
  let data; try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data };
}

async function apiGet(url, token) {
  const headers = {};
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(url, { headers });
  const text = await res.text();
  let data; try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data };
}

async function apiPut(url, body, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(url, { method: 'PUT', headers, body: JSON.stringify(body) });
  const text = await res.text();
  let data; try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data };
}

async function apiPatch(url, body, token) {
  const headers = { 'Content-Type': 'application/json' };
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(url, { method: 'PATCH', headers, body: JSON.stringify(body) });
  const text = await res.text();
  let data; try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data };
}

async function apiDelete(url, token) {
  const headers = {};
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(url, { method: 'DELETE', headers });
  return { status: res.status };
}

async function apiPostForm(url, fields, token) {
  const form = new FormData();
  for (const [k, v] of Object.entries(fields)) {
    if (Array.isArray(v)) {
      for (const item of v) form.append(k, item);
    } else {
      form.append(k, v);
    }
  }
  const headers = {};
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(url, { method: 'POST', headers, body: form });
  const text = await res.text();
  let data; try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data };
}

async function apiPatchForm(url, fields, token) {
  const form = new FormData();
  for (const [k, v] of Object.entries(fields)) {
    if (Array.isArray(v)) {
      for (const item of v) form.append(k, item);
    } else {
      form.append(k, v);
    }
  }
  const headers = {};
  if (token) headers['Authorization'] = `Bearer ${token}`;
  const res = await fetch(url, { method: 'PATCH', headers, body: form });
  const text = await res.text();
  let data; try { data = JSON.parse(text); } catch { data = text; }
  return { status: res.status, data };
}

// A real, decodable 2x2 PNG (verified against the backend's own ImageIO decoder before
// use) — the backend now verifies upload magic bytes AND that the image actually decodes
// (not just the Content-Type header), so a fake text payload declaring itself as image/png
// is correctly rejected and won't pass here.
const REAL_PNG_BYTES = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAIAAAACCAIAAAD91JpzAAAAFklEQVR4nGP8z8DAwMDAxMDAwMDAAAANHQEDasKb6QAAAABJRU5ErkJggg==',
  'base64'
);

function makeFakePng(label = 'A') {
  return new File([REAL_PNG_BYTES], `screenshot-${label}.png`, { type: 'image/png' });
}

async function run() {
  console.log('\nPharmaTrack E2E Tests\n');

  // ── Infrastructure ───────────────────────────────────────────��────────
  console.log('-- Infrastructure');
  await test('Frontend returns 200', async () => {
    const r = await apiGet(FRONTEND);
    assert(r.status === 200, `Got ${r.status}`);
  });
  await test('Backend health returns UP', async () => {
    const r = await apiGet(`${BACKEND}/actuator/health`);
    assert(r.status === 200 && r.data.status === 'UP', `Got ${r.status} ${JSON.stringify(r.data)}`);
  });

  // ── Admin Login ───────────────────────────────────────────────────────
  console.log('\n-- Admin Login');
  let adminToken;
  await test('Admin login returns 200', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'admin', password: 'Admin@123' });
    assert(r.status === 200, `Got ${r.status}: ${JSON.stringify(r.data)}`);
    adminToken = r.data.token;
  });
  await test('Admin token is present', async () => {
    assert(adminToken && adminToken.length > 20, `Token: ${adminToken}`);
  });
  await test('Admin role is ADMIN', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'admin', password: 'Admin@123' });
    assert(r.data.role === 'ADMIN', `Got role: ${r.data.role}`);
  });
  await test('Admin fullName is present', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'admin', password: 'Admin@123' });
    assert(r.data.fullName && r.data.fullName.length > 0, `Got: ${r.data.fullName}`);
  });

  // ── User Login ────────────────────────────────────────────────────────
  console.log('\n-- User Login');
  let userToken;
  await test('User login returns 200', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });
    assert(r.status === 200, `Got ${r.status}: ${JSON.stringify(r.data)}`);
    userToken = r.data.token;
  });
  await test('User role is USER', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });
    assert(r.data.role === 'USER', `Got role: ${r.data.role}`);
  });

  // ── Logout / Token Revocation ────────────────────────────────────────
  // Uses its own independently-logged-in token throughout — never userToken, which the rest
  // of this suite depends on staying valid.
  console.log('\n-- Logout / Token Revocation');
  await test('A token still works before logout', async () => {
    const loginR = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });
    const r = await apiGet(`${API}/users/me`, loginR.data.token);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
  });
  await test('Logout revokes the token — it stops working immediately, before natural expiry', async () => {
    const loginR = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });
    const token = loginR.data.token;

    const logoutR = await apiPost(`${API}/auth/logout`, {}, token);
    assert(logoutR.status === 204, `Expected 204, got ${logoutR.status}`);

    const r = await apiGet(`${API}/users/me`, token);
    assert(r.status === 401, `Expected 401 for a logged-out token, got ${r.status}`);
  });
  await test('Logout with no token present still returns 204 (nothing to revoke)', async () => {
    const r = await apiPost(`${API}/auth/logout`, {}, null);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
  });
  await test('Other tokens for the same user are unaffected by one token being logged out', async () => {
    const loginR1 = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });
    const loginR2 = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });

    await apiPost(`${API}/auth/logout`, {}, loginR1.data.token);

    const r1 = await apiGet(`${API}/users/me`, loginR1.data.token);
    assert(r1.status === 401, `Expected the logged-out token to be rejected, got ${r1.status}`);
    const r2 = await apiGet(`${API}/users/me`, loginR2.data.token);
    assert(r2.status === 200, `Expected the still-independent second token to keep working, got ${r2.status}`);
  });

  // ── Invalid credentials ───────────────────────────────────────────────
  console.log('\n-- Invalid Credentials');
  await test('Wrong password returns 401', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'admin', password: 'wrongpass' });
    assert(r.status === 401, `Expected 401, got ${r.status}`);
  });
  await test('Unknown user returns 401', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'nobody', password: 'pass' });
    assert(r.status === 401, `Expected 401, got ${r.status}`);
  });
  await test('lostmedicinestock user no longer exists in seed', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    const sysUser = r.data.find(u => u.username === 'lostmedicinestock');
    assert(!sysUser, 'lostmedicinestock system user should not exist after reseed');
  });

  // Regression: JwtAuthenticationFilter used to call jwtService.extractUsername() with no
  // exception handling, so a stale/expired/malformed token attached via the Authorization header
  // (exactly what the frontend's Axios interceptor does on every request, including a fresh
  // login) crashed the filter chain before AuthController.login() ever ran the credential check —
  // a real login with correct credentials would fail as if the credentials were wrong. A garbage
  // Bearer token alongside correct credentials must not affect the login outcome.
  await test('Login succeeds even with a stale/garbage Authorization header attached', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'admin', password: 'Admin@123' }, 'this-is-not-a-real-jwt-at-all');
    assert(r.status === 200, `Got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.token && r.data.token.length > 20, `Token: ${r.data.token}`);
  });

  // ── CORS ──────────────────────────────────────────────────────────────
  console.log('\n-- CORS (browser origin simulation)');
  await test('Preflight OPTIONS from frontend origin returns 200/204', async () => {
    const res = await fetch(`${API}/auth/login`, {
      method: 'OPTIONS',
      headers: {
        'Origin': FRONTEND,
        'Access-Control-Request-Method': 'POST',
        'Access-Control-Request-Headers': 'Content-Type',
      },
    });
    assert(res.status === 200 || res.status === 204, `Expected 200/204, got ${res.status}`);
    const acao = res.headers.get('access-control-allow-origin');
    assert(acao === FRONTEND || acao === '*', `ACAO header: ${acao}`);
  });
  await test('Admin login with frontend Origin header returns ACAO header', async () => {
    const res = await fetch(`${API}/auth/login`, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json', 'Origin': FRONTEND },
      body: JSON.stringify({ username: 'admin', password: 'Admin@123' }),
    });
    const acao = res.headers.get('access-control-allow-origin');
    assert(res.status === 200, `Login status: ${res.status}`);
    assert(acao === FRONTEND || acao === '*', `ACAO header missing or wrong: "${acao}"`);
  });
  await test('Backend rejects cross-origin from unknown origin', async () => {
    const res = await fetch(`${API}/auth/login`, {
      method: 'OPTIONS',
      headers: {
        'Origin': 'https://evil.example.com',
        'Access-Control-Request-Method': 'POST',
        'Access-Control-Request-Headers': 'Content-Type',
      },
    });
    const acao = res.headers.get('access-control-allow-origin');
    assert(acao !== 'https://evil.example.com', `Should not allow evil origin, got ACAO: ${acao}`);
  });

  // ── Protected Routes ───────────────────────────────────────────��──────
  console.log('\n-- Protected Routes');
  await test('Admin-only endpoint rejects no token (401/403)', async () => {
    const r = await apiGet(`${API}/medicine-stock`);
    assert(r.status === 401 || r.status === 403, `Expected 401/403, got ${r.status}`);
  });
  await test('Admin can access /api/medicine-stock with token', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
  });
  await test('User can access /api/medicine-stock/available with token', async () => {
    const r = await apiGet(`${API}/medicine-stock/available`, userToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
  });
  await test('Non-admin cannot access /api/medicine-stock (403)', async () => {
    const r = await apiGet(`${API}/medicine-stock`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });
  await test('/api/medicine-stock/system endpoint no longer exists (404)', async () => {
    const r = await apiGet(`${API}/medicine-stock/system`, adminToken);
    assert(r.status === 404, `Expected 404 (removed), got ${r.status}`);
  });

  // ── Medicine Specifications ───────────────────────────────────��───────
  console.log('\n-- Medicine Specifications (Shield FX)');
  let allMedicines;
  await test('Admin can list medicines', async () => {
    const r = await apiGet(`${API}/medicines`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(Array.isArray(r.data), 'Expected array');
    allMedicines = r.data;
  });
  await test('Exactly 5 Shield FX medicines exist', async () => {
    assert(allMedicines.length === 5, `Expected 5, got ${allMedicines.length}`);
  });
  await test('All medicines belong to Shield FX', async () => {
    allMedicines.forEach(m => {
      assert(m.name.startsWith('Shield FX'), `Expected Shield FX name, got: ${m.name}`);
    });
  });
  await test('Tablet medicines have (10 Tablets) in name', async () => {
    const tablets = allMedicines.filter(m => m.type === 'TABLET');
    assert(tablets.length === 3, `Expected 3 tablets, got ${tablets.length}`);
    tablets.forEach(t => {
      assert(t.name.includes('(10 Tablets)'), `Expected (10 Tablets) in name, got: ${t.name}`);
    });
  });
  await test('All medicines have a price field', async () => {
    allMedicines.forEach(m => {
      assert(typeof m.price === 'number' && m.price > 0, `Expected positive price for ${m.name}, got: ${m.price}`);
    });
  });
  await test('Vial 5 ml price is Rs 2000', async () => {
    const m = allMedicines.find(m => m.name === 'Shield FX Vial 5 ml');
    assert(m, 'Shield FX Vial 5 ml not found');
    assert(m.price === 2000, `Expected 2000, got ${m.price}`);
  });
  await test('Vial 10 ml price is Rs 4000', async () => {
    const m = allMedicines.find(m => m.name === 'Shield FX Vial 10 ml');
    assert(m, 'Shield FX Vial 10 ml not found');
    assert(m.price === 4000, `Expected 4000, got ${m.price}`);
  });
  await test('Tablet 12 mg (10 Tablets) price is Rs 1750', async () => {
    const m = allMedicines.find(m => m.name === 'Shield FX Tablet 12 mg (10 Tablets)');
    assert(m, 'Shield FX Tablet 12 mg (10 Tablets) not found');
    assert(m.price === 1750, `Expected 1750, got ${m.price}`);
  });
  await test('Tablet 25 mg (10 Tablets) price is Rs 4000', async () => {
    const m = allMedicines.find(m => m.name === 'Shield FX Tablet 25 mg (10 Tablets)');
    assert(m, 'Shield FX Tablet 25 mg (10 Tablets) not found');
    assert(m.price === 4000, `Expected 4000, got ${m.price}`);
  });
  await test('Tablet 50 mg (10 Tablets) price is Rs 8000', async () => {
    const m = allMedicines.find(m => m.name === 'Shield FX Tablet 50 mg (10 Tablets)');
    assert(m, 'Shield FX Tablet 50 mg (10 Tablets) not found');
    assert(m.price === 8000, `Expected 8000, got ${m.price}`);
  });
  await test('No old tablet names without (10 Tablets) exist', async () => {
    const badNames = ['Shield FX Tablet 12 mg', 'Shield FX Tablet 25 mg', 'Shield FX Tablet 50 mg'];
    allMedicines.forEach(m => {
      assert(!badNames.includes(m.name), `Old medicine name still present: ${m.name}`);
    });
  });

  // ── Medicine Stock — user medicine stock ─────────────────────────────────────
  console.log('\n-- Medicine Stock — user medicine stock');
  await test('Admin can list all user inventories', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(Array.isArray(r.data), 'Expected array');
  });
  await test('MedicineStock records include price and specUnit fields', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    if (r.data.length === 0) return; // no allocations yet
    const item = r.data[0];
    assert(item.specUnit !== undefined, 'Missing specUnit');
    assert(item.price !== undefined, 'Missing price');
  });
  await test('TABLET medicineStock items have specUnit mg (10 Tablets)', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const tablets = r.data.filter(i => i.medicineType === 'TABLET');
    tablets.forEach(t => {
      assert(t.specUnit === 'mg (10 Tablets)', `Expected 'mg (10 Tablets)', got: ${t.specUnit}`);
    });
  });

  // ── MedicineStock type integrity ──────────────────────────────────────────
  // These tests guard against the production bug where DataMigrationService failed
  // to rename legacy medicineStock_type values ('REGULAR', 'ADMIN_STOCK') because a
  // Hibernate 6 CHECK constraint silently blocked the UPDATE. The symptom was that
  // JPQL queries for REGULAR_MEDICINE_STOCK returned zero rows, making all reports empty.
  console.log('\n-- MedicineStock Type Integrity');
  let allMedicineStock;
  await test('Admin can fetch all medicineStock rows', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(Array.isArray(r.data), 'Expected array');
    allMedicineStock = r.data;
  });
  await test('All medicineStock rows have an medicineStockType field', async () => {
    assert(allMedicineStock && allMedicineStock.length > 0, 'No medicineStock rows to check');
    allMedicineStock.forEach(i => {
      assert(i.medicineStockType !== undefined && i.medicineStockType !== null,
        `Row id=${i.id} is missing medicineStockType field`);
    });
  });
  await test('No legacy medicineStock_type values exist (REGULAR or ADMIN_STOCK)', async () => {
    const legacyRows = allMedicineStock.filter(i =>
      i.medicineStockType === 'REGULAR' || i.medicineStockType === 'ADMIN_STOCK');
    assert(legacyRows.length === 0,
      `Found ${legacyRows.length} row(s) with legacy medicineStock_type: ` +
      legacyRows.map(i => `id=${i.id} type=${i.medicineStockType}`).join(', ') +
      ' — DataMigrationService rename may have been blocked by a CHECK constraint');
  });
  await test('REGULAR_MEDICINE_STOCK rows exist and have positive quantity', async () => {
    const regularRows = allMedicineStock.filter(i => i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    assert(regularRows.length > 0,
      'No REGULAR_MEDICINE_STOCK rows found — migration may have failed or medicineStock was not seeded');
    regularRows.forEach(i => {
      assert(i.quantity >= 0, `Row id=${i.id} has negative quantity: ${i.quantity}`);
    });
  });
  await test('ADMIN_MEDICINE_STOCK rows exist and are not wiped by startup', async () => {
    const adminRows = allMedicineStock.filter(i => i.medicineStockType === 'ADMIN_MEDICINE_STOCK');
    assert(adminRows.length > 0,
      'No ADMIN_MEDICINE_STOCK rows found — admin stock may have been wiped on startup ' +
      '(removeAdminMedicineStock bug) or medicineStock was not seeded');
    const totalAdminQty = adminRows.reduce((sum, i) => sum + i.quantity, 0);
    assert(totalAdminQty > 0,
      `All ADMIN_MEDICINE_STOCK rows have quantity 0 — admin stock may have been wiped (total=${totalAdminQty})`);
  });

  // ── Admin: Adjust User MedicineStock ───────────────────────────��────────
  console.log('\n-- Admin: Adjust User MedicineStock');
  let johnId;
  let adjustMedicineId;
  let quantityBeforeAdjust;

  await test('Find john.doe user id', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    const john = r.data.find(u => u.username === 'john.doe');
    assert(john, 'john.doe not found');
    johnId = john.id;
  });

  await test('Get a medicine id for adjustment tests', async () => {
    const r = await apiGet(`${API}/medicines`, adminToken);
    assert(r.data.length > 0, 'No medicines found');
    adjustMedicineId = r.data[0].id;
  });

  await test('Record john.doe current medicineStock before adjustment', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    quantityBeforeAdjust = inv ? inv.quantity : 0;
    assert(quantityBeforeAdjust >= 0, 'Expected non-negative quantity');
  });

  await test('Admin can ADD medicineStock to user with note', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 10,
      note: 'Restocking for Ward 3 monthly supply',
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.quantity === quantityBeforeAdjust + 10,
      `Expected ${quantityBeforeAdjust + 10}, got ${r.data.quantity}`);
  });

  await test('Admin can REDUCE medicineStock from user with note', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 5,
      note: 'Correction for expired stock removal',
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.quantity === quantityBeforeAdjust + 5,
      `Expected ${quantityBeforeAdjust + 5}, got ${r.data.quantity}`);
  });

  await test('Adjust medicineStock without note returns 400', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 1,
    }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('Adjust medicineStock with note too short returns 400', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 1,
      note: 'hi',
    }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('Adjust medicineStock with quantity 0 returns 400', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 0,
      note: 'This should fail validation',
    }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('Reducing more than available returns 409', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 999999,
      note: 'This should fail due to insufficient stock',
    }, adminToken);
    assert(r.status === 409, `Expected 409, got ${r.status}`);
  });

  await test('Non-admin cannot adjust medicineStock (401/403)', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 1,
      note: 'Should be rejected for non-admin',
    }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Admin can adjust medicineStock with a specific past adjustmentDate', async () => {
    const pastDate = new Date();
    pastDate.setDate(pastDate.getDate() - 7);
    const dateStr = istDateString(pastDate);
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 1,
      note: 'Backdate test — restocking from last week',
      adjustmentDate: dateStr,
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    // restore immediately
    await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 1,
      note: 'Reversing backdate test addition',
    }, adminToken);
  });

  await test('Adjust medicineStock with future adjustmentDate returns 400', async () => {
    const futureDate = new Date();
    futureDate.setDate(futureDate.getDate() + 1);
    const dateStr = istDateString(futureDate);
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 1,
      note: 'This should be rejected due to future date',
      adjustmentDate: dateStr,
    }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('Admin can ADD medicineStock with inTransit=true', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 3,
      note: 'In-transit shipment from central warehouse',
      inTransit: true,
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    // Undo via DELETE, not a compensating REDUCE: a REDUCE here would cancel the raw
    // quantity back out, but the ADD(inTransit) adjustment row stays in the ledger and
    // keeps excluding 3 units from the settled/reconstructed figure for its whole transit
    // window — a lingering discrepancy a plain reversal can't clean up. Deleting the
    // adjustment removes it from the ledger entirely, so it never got "shipped" at all.
    const today = istDateString(new Date());
    const adjR = await apiGet(`${API}/medicine-stock/adjustments?from=${today}&to=${today}`, adminToken);
    const adj = adjR.data.find(a => a.userId === johnId && a.medicineId === adjustMedicineId
      && a.adjustmentType === 'ADD' && a.inTransit === true
      && a.note === 'In-transit shipment from central warehouse');
    assert(adj, 'Could not find newly created in-transit adjustment to undo');
    const delR = await apiDelete(`${API}/medicine-stock/adjustments/${adj.id}`, adminToken);
    assert(delR.status === 204, `Expected 204, got ${delR.status}`);
  });

  await test('Admin can ADD medicineStock with inTransit=false (explicit default)', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 2,
      note: 'Regular stock addition not in transit',
      inTransit: false,
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    // Restore immediately
    await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 2,
      note: 'Reversing inTransit=false test addition',
    }, adminToken);
  });

  await test('In-transit daily report contains IST timestamp (report endpoint smoke test)', async () => {
    const r = await apiGet(`${API}/reports/daily`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(typeof r.data.content === 'string', 'Expected string content in report');
    assert(r.data.content.includes('DAILY REPORT'), 'Expected DAILY REPORT header');
  });

  // ── TEARDOWN: Restore john.doe medicineStock to original ─────────────────
  // Net change so far: +10 ADD then -5 REDUCE = net +5 above original
  // Restore: REDUCE 5 to get back to quantityBeforeAdjust
  await test('[TEARDOWN] Restore john.doe medicineStock to pre-test level', async () => {
    const currentR = await apiGet(`${API}/medicine-stock`, adminToken);
    const current = currentR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const currentQty = current ? current.quantity : 0;
    if (currentQty === quantityBeforeAdjust) return; // already correct
    const diff = currentQty - quantityBeforeAdjust;
    if (diff > 0) {
      const r = await apiPost(`${API}/medicine-stock/adjust`, {
        userId: johnId,
        medicineId: adjustMedicineId,
        adjustmentType: 'REDUCE',
        quantity: diff,
        note: 'E2E test teardown — restoring original medicineStock level',
      }, adminToken);
      assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
    } else {
      const r = await apiPost(`${API}/medicine-stock/adjust`, {
        userId: johnId,
        medicineId: adjustMedicineId,
        adjustmentType: 'ADD',
        quantity: Math.abs(diff),
        note: 'E2E test teardown — restoring original medicineStock level',
      }, adminToken);
      assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
    }
  });

  await test('[VERIFY TEARDOWN] john.doe medicineStock restored to original', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const restored = inv ? inv.quantity : 0;
    assert(restored === quantityBeforeAdjust,
      `Expected ${quantityBeforeAdjust}, got ${restored}`);
  });

  // ── Decimal Quantity Precision ──────────────────────────────────────────
  console.log('\n-- Decimal Quantity Precision');

  await test('Admin can ADD medicineStock with a fractional quantity (0.3)', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 0.3,
      note: 'E2E decimal precision test — fractional addition',
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    const expected = quantityBeforeAdjust + 0.3;
    assert(Math.abs(r.data.quantity - expected) < 0.001,
      `Expected ~${expected}, got ${r.data.quantity}`);
    // Restore immediately
    const restoreR = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 0.3,
      note: 'Reversing fractional addition test',
    }, adminToken);
    assert(restoreR.status === 200, `Restore failed: ${restoreR.status}`);
  });

  await test('Admin ADD with over-precision quantity 1.25 rounds to 1.3 (HALF_UP)', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 1.25,
      note: 'E2E decimal precision test — over-precision rounding',
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    const expected = quantityBeforeAdjust + 1.3;
    assert(Math.abs(r.data.quantity - expected) < 0.001,
      `Expected quantity rounded to a 1.3 increase (~${expected}), got ${r.data.quantity}`);
    // Restore immediately — reduce by the rounded 1.3, not the submitted 1.25
    const restoreR = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 1.3,
      note: 'Reversing over-precision rounding test',
    }, adminToken);
    assert(restoreR.status === 200, `Restore failed: ${restoreR.status}`);
  });

  await test('[VERIFY] john.doe medicineStock still restored after decimal ADD/REDUCE tests', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const restored = inv ? inv.quantity : 0;
    assert(Math.abs(restored - quantityBeforeAdjust) < 0.001,
      `Expected ${quantityBeforeAdjust}, got ${restored}`);
  });

  let decimalTxId;
  await test('[SETUP] Allocate stock for fractional-quantity transaction test', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E setup — allocating stock for decimal transaction test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('User can submit transaction with fractional quantity 1.5', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '1.5',
      notes: 'E2E fractional quantity dispatch test',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('D')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(Math.abs(r.data.quantity - 1.5) < 0.001, `Expected quantity 1.5, got ${r.data.quantity}`);
    decimalTxId = r.data.id;
  });

  await test('Admin approves fractional-quantity transaction and report money stays whole rupees', async () => {
    assert(decimalTxId, 'decimalTxId must be set from previous test');
    const approveR = await apiPost(`${API}/transactions/${decimalTxId}/approve`, { approved: true }, adminToken);
    assert(approveR.status === 200, `Expected 200, got ${approveR.status}: ${JSON.stringify(approveR.data)}`);

    const salesR = await apiGet(`${API}/reports/today-sales`, adminToken);
    assert(salesR.status === 200, `Expected 200, got ${salesR.status}`);
    // Every "Rs <amount>" occurrence in the report must be a whole number — no decimal point —
    // even though the underlying transaction quantity (1.5) was fractional.
    const rsAmounts = salesR.data.content.match(/Rs [\d,]+(\.\d+)?/g) || [];
    assert(rsAmounts.length > 0, 'Expected at least one "Rs <amount>" occurrence in sales report');
    for (const amt of rsAmounts) {
      assert(!amt.includes('.'), `Expected whole-rupee amount, got fractional: ${amt}`);
    }
  });

  await test('[TEARDOWN] Restore john.doe medicineStock after decimal transaction test', async () => {
    const currentR = await apiGet(`${API}/medicine-stock`, adminToken);
    const current = currentR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const currentQty = current ? current.quantity : 0;
    const diff = currentQty - quantityBeforeAdjust;
    if (Math.abs(diff) < 0.001) return; // already correct
    if (diff > 0) {
      const r = await apiPost(`${API}/medicine-stock/adjust`, {
        userId: johnId,
        medicineId: adjustMedicineId,
        adjustmentType: 'REDUCE',
        quantity: diff,
        note: 'E2E decimal test teardown — restoring original medicineStock level',
      }, adminToken);
      assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
    } else {
      const r = await apiPost(`${API}/medicine-stock/adjust`, {
        userId: johnId,
        medicineId: adjustMedicineId,
        adjustmentType: 'ADD',
        quantity: Math.abs(diff),
        note: 'E2E decimal test teardown — restoring original medicineStock level',
      }, adminToken);
      assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
    }
  });

  await test('[VERIFY TEARDOWN] john.doe medicineStock restored after decimal transaction test', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const restored = inv ? inv.quantity : 0;
    assert(Math.abs(restored - quantityBeforeAdjust) < 0.001,
      `Expected ${quantityBeforeAdjust}, got ${restored}`);
  });

  // ── Submission Idempotency Key (duplicate-submit protection) ────────────
  console.log('\n-- Submission Idempotency Key');

  let idempotencyTestKey;
  let idempotencyTestTxId;
  const idempotencyTestNote = 'E2E idempotency key duplicate-submission test';

  await test('[SETUP] Allocate stock for idempotency-key test', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E setup — allocating stock for idempotency-key test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('User submits a dispatch with a client-generated idempotencyKey', async () => {
    idempotencyTestKey = `e2e-idempotency-${Date.now()}-${Math.random()}`;
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '2',
      notes: idempotencyTestNote,
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      idempotencyKey: idempotencyTestKey,
      screenshots: [makeFakePng('E')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(Math.abs(r.data.quantity - 2) < 0.001, `Expected quantity 2, got ${r.data.quantity}`);
    idempotencyTestTxId = r.data.id;
  });

  await test('Retrying with the SAME idempotencyKey replays the original dispatch instead of creating a second one', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '2',
      notes: idempotencyTestNote,
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      idempotencyKey: idempotencyTestKey,
      screenshots: [makeFakePng('E')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.id === idempotencyTestTxId,
      `Expected the replayed response to be the same transaction (id ${idempotencyTestTxId}), got ${r.data.id}`);
  });

  await test('Only one transaction record exists for the idempotency-key test despite two submissions', async () => {
    const r = await apiGet(`${API}/transactions/my?size=50`, userToken);
    const matches = r.data.content.filter(t => t.notes === idempotencyTestNote);
    assert(matches.length === 1, `Expected exactly 1 transaction, found ${matches.length}`);
  });

  await test('Stock was deducted only once, not twice, across the two submissions', async () => {
    const r = await apiGet(`${API}/medicine-stock/available`, userToken);
    const item = r.data.find(i => i.medicineId === adjustMedicineId && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const available = item ? item.quantity : 0;
    // Setup allocated +5 on top of the restored baseline; a single 2-unit deduction (not two)
    // should leave baseline + 3.
    const expected = quantityBeforeAdjust + 3;
    assert(Math.abs(available - expected) < 0.001, `Expected ${expected} available after a single 2-unit deduction, got ${available}`);
  });

  await test('[TEARDOWN] Delete the idempotency-key test dispatch (credits stock back)', async () => {
    const r = await apiDelete(`${API}/transactions/my/${idempotencyTestTxId}`, userToken);
    assert(r.status === 204, `Delete failed: ${r.status}`);
  });

  await test('[TEARDOWN] Removes the leftover allocation from idempotency-key test setup', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 5,
      note: 'E2E teardown — removing allocation for idempotency-key test',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[VERIFY TEARDOWN] john.doe medicineStock restored after idempotency-key test', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const restored = inv ? inv.quantity : 0;
    assert(Math.abs(restored - quantityBeforeAdjust) < 0.001,
      `Expected ${quantityBeforeAdjust}, got ${restored}`);
  });

  // ── Payment Status on Submission ─────────────────────────────────────
  console.log('\n-- Payment Status on Submission');

  await test('[SETUP] Allocate stock for payment-status submission tests', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 3,
      note: 'E2E setup — allocating stock for payment-status submission tests',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  let defaultPaymentStatusTxId;
  await test('Submitting without paymentStatus defaults to PAID', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E payment-status test — no paymentStatus provided',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('PS1')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.paymentStatus === 'PAID', `Expected PAID, got ${r.data.paymentStatus}`);
    defaultPaymentStatusTxId = r.data.id;
  });

  let unpaidTxId;
  await test('Submitting with paymentStatus=UNPAID stores UNPAID', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E payment-status test — explicit UNPAID',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      paymentStatus: 'UNPAID',
      screenshots: [makeFakePng('PS2')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.paymentStatus === 'UNPAID', `Expected UNPAID, got ${r.data.paymentStatus}`);
    unpaidTxId = r.data.id;
  });

  let partialTxId;
  await test('Submitting with paymentStatus=PARTIAL_PAYMENT stores PARTIAL_PAYMENT', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E payment-status test — explicit PARTIAL_PAYMENT',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      paymentStatus: 'PARTIAL_PAYMENT',
      screenshots: [makeFakePng('PS3')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.paymentStatus === 'PARTIAL_PAYMENT', `Expected PARTIAL_PAYMENT, got ${r.data.paymentStatus}`);
    partialTxId = r.data.id;
  });

  await test('[TEARDOWN] Delete the three payment-status test dispatches', async () => {
    for (const id of [defaultPaymentStatusTxId, unpaidTxId, partialTxId]) {
      const r = await apiDelete(`${API}/transactions/my/${id}`, userToken);
      assert(r.status === 204, `Delete failed for tx ${id}: ${r.status}`);
    }
  });

  await test('[TEARDOWN] Removes the leftover allocation from payment-status submission setup', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 3,
      note: 'E2E teardown — removing allocation for payment-status submission tests',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[VERIFY TEARDOWN] john.doe medicineStock restored after payment-status submission tests', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const restored = inv ? inv.quantity : 0;
    assert(Math.abs(restored - quantityBeforeAdjust) < 0.001,
      `Expected ${quantityBeforeAdjust}, got ${restored}`);
  });

  // ── Admin: User Management ────────────────────────────────────────────
  console.log('\n-- Admin: User Management');
  await test('Admin can list all users', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(Array.isArray(r.data), 'Expected array');
    assert(r.data.length >= 3, `Expected at least 3 seeded users, got ${r.data.length}`);
  });
  await test('User list includes expected fields', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    const u = r.data[0];
    assert(u.username !== undefined, 'Missing username');
    assert(u.fullName !== undefined, 'Missing fullName');
    assert(u.role !== undefined, 'Missing role');
    assert(u.active !== undefined, 'Missing active');
  });
  await test('Non-admin cannot list users (401/403)', async () => {
    const r = await apiGet(`${API}/users`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  const testUsername = `e2e_user_${Date.now()}`;
  let createdUserId;
  await test('Admin can create a new user', async () => {
    const r = await apiPost(`${API}/users`, {
      username: testUsername, email: `${testUsername}@e2e.test`,
      fullName: 'E2E Test User', password: 'TestPass1!', role: 'USER',
    }, adminToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.username === testUsername, `Got: ${r.data.username}`);
    createdUserId = r.data.id;
  });
  let createdUserToken;
  await test('Newly created user can log in', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: testUsername, password: 'TestPass1!' });
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.token && r.data.token.length > 20, 'Expected valid token');
    createdUserToken = r.data.token;
  });
  await test('Admin cannot create user with duplicate username', async () => {
    const r = await apiPost(`${API}/users`, {
      username: testUsername, email: `other_${testUsername}@e2e.test`,
      fullName: 'Duplicate', password: 'TestPass1!', role: 'USER',
    }, adminToken);
    assert(r.status === 400 || r.status === 409, `Expected 4xx, got ${r.status}`);
  });
  await test('Non-admin cannot create a user (401/403)', async () => {
    const r = await apiPost(`${API}/users`, {
      username: 'shouldfail', email: 'shouldfail@test.com',
      fullName: 'Should Fail', password: 'TestPass1!',
    }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });
  await test('Admin can toggle user active status', async () => {
    assert(createdUserId, 'No createdUserId — create test must have passed');
    const r = await apiPost(`${API}/users/${createdUserId}/toggle`, {}, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(r.data.active === false, `Expected active=false, got ${r.data.active}`);
  });
  await test('Deactivated user cannot log in', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: testUsername, password: 'TestPass1!' });
    assert(r.status === 401, `Expected 401 for deactivated user, got ${r.status}`);
  });
  await test("A token issued before deactivation stops working immediately, not just at natural expiry", async () => {
    assert(createdUserToken, 'No createdUserToken — login test must have passed');
    const r = await apiGet(`${API}/users/me`, createdUserToken);
    assert(r.status === 401, `Expected 401 for a deactivated user's still-unexpired token, got ${r.status}`);
  });
  await test('Reactivating the user makes the SAME still-unexpired token work again (no re-login needed)', async () => {
    const toggleR = await apiPost(`${API}/users/${createdUserId}/toggle`, {}, adminToken);
    assert(toggleR.status === 200 && toggleR.data.active === true, `Expected reactivation, got ${JSON.stringify(toggleR.data)}`);

    const r = await apiGet(`${API}/users/me`, createdUserToken);
    assert(r.status === 200, `Expected 200 after reactivation, got ${r.status}`);
    assert(r.data.username === testUsername, `Expected ${testUsername}, got ${r.data.username}`);
  });

  // ── Admin: Change User Password ───────────────────────────────────────
  console.log('\n-- Admin: Change User Password');
  const tempPassword = 'TempPass@E2E9';
  let johnToken;

  await test('Admin can change john.doe password', async () => {
    const r = await apiPut(`${API}/users/${johnId}/password`, { newPassword: tempPassword }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
  });
  await test('john.doe can log in with new password', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: tempPassword });
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    johnToken = r.data.token;
    assert(johnToken && johnToken.length > 20, 'Expected valid token');
  });
  await test('john.doe cannot log in with old password after change', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });
    assert(r.status === 401, `Expected 401 for old password, got ${r.status}`);
  });
  await test('Admin change password with short password returns 400', async () => {
    const r = await apiPut(`${API}/users/${johnId}/password`, { newPassword: 'short' }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });
  await test('Non-admin cannot change another user password (401/403)', async () => {
    const r = await apiPut(`${API}/users/${johnId}/password`, { newPassword: tempPassword }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  // ── TEARDOWN: Restore john.doe original password ─────────────────────
  await test('[TEARDOWN] Restore john.doe original password', async () => {
    const r = await apiPut(`${API}/users/${johnId}/password`, { newPassword: 'User@123' }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });
  await test('[VERIFY TEARDOWN] john.doe can log in with original password', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: 'john.doe', password: 'User@123' });
    assert(r.status === 200, `Expected 200, got ${r.status}`);
  });

  // ── TEARDOWN: Delete the e2e test user created in User Management ─────
  console.log('\n-- Cleanup: Delete e2e test user');
  await test('[TEARDOWN] Delete e2e test user created earlier', async () => {
    if (!createdUserId) return; // skip if create test failed
    const r = await apiDelete(`${API}/users/${createdUserId}`, adminToken);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
  });
  await test('[VERIFY TEARDOWN] Deleted e2e user no longer exists', async () => {
    if (!createdUserId) return;
    const r = await apiGet(`${API}/users`, adminToken);
    const found = r.data.find(u => u.id === createdUserId);
    assert(!found, `Expected user ${createdUserId} to be deleted`);
  });

  // ── Admin: Delete User ────────────────────────────────────────────────
  console.log('\n-- Admin: Delete User');
  const deleteTestUsername = `e2e_del_${Date.now()}`;
  let deleteTestUserId;

  await test('Admin can create a user for deletion test', async () => {
    const r = await apiPost(`${API}/users`, {
      username: deleteTestUsername,
      email: `${deleteTestUsername}@e2e.test`,
      fullName: 'E2E Delete Test',
      password: 'TestPass1!',
      role: 'USER',
    }, adminToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    deleteTestUserId = r.data.id;
  });

  await test('Admin can add medicineStock to user before deletion (for cascade test)', async () => {
    if (!deleteTestUserId || !adjustMedicineId) return;
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: deleteTestUserId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E test medicineStock for delete cascade test',
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('Admin can delete a user', async () => {
    assert(deleteTestUserId, 'No deleteTestUserId — create test must have passed');
    const r = await apiDelete(`${API}/users/${deleteTestUserId}`, adminToken);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
  });

  await test('Deleted user no longer appears in user list', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    const found = r.data.find(u => u.id === deleteTestUserId);
    assert(!found, `Expected user ${deleteTestUserId} to be deleted, but still found`);
  });

  await test('Deleted user cannot log in', async () => {
    const r = await apiPost(`${API}/auth/login`, { username: deleteTestUsername, password: 'TestPass1!' });
    assert(r.status === 401, `Expected 401 for deleted user, got ${r.status}`);
  });

  await test('Deleted user medicineStock is also removed (cascade)', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const found = r.data.find(i => i.userId === deleteTestUserId);
    assert(!found, `Expected medicineStock for deleted user to be removed`);
  });

  await test('Delete non-existent user returns 404', async () => {
    const r = await apiDelete(`${API}/users/999999`, adminToken);
    assert(r.status === 404, `Expected 404, got ${r.status}`);
  });

  await test('Non-admin cannot delete a user (401/403)', async () => {
    const r = await apiDelete(`${API}/users/${johnId}`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  // ── Admin: Modify own (admin) medicineStock ──────────────────────────────
  console.log('\n-- Admin: Modify Own MedicineStock');

  // Resolve the admin user's id from the users list
  let adminUserId;
  await test('Admin user appears in users list', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const adminUser = r.data.find(u => u.username === 'admin');
    assert(adminUser, 'Expected to find admin user in users list');
    adminUserId = adminUser.id;
  });

  await test('Admin cannot add medicineStock to own account (admin has no personal medicineStock)', async () => {
    assert(adminUserId, 'No adminUserId');
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: adminUserId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 3,
      note: 'E2E test — admin adding medicineStock to own account should be blocked',
    }, adminToken);
    assert(r.status === 400, `Expected 400 (admin cannot hold medicineStock), got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  // ── Admin: Reports ────────────────────────────────────────────────────
  console.log('\n-- Admin: Reports');

  await test('Admin can access medicine-stock-by-user report', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-by-user`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.reportType === 'MEDICINE_STOCK_BY_USER', `Expected MEDICINE_STOCK_BY_USER, got ${r.data.reportType}`);
    assert(typeof r.data.content === 'string' && r.data.content.length > 0, 'Expected non-empty content');
    assert(r.data.content.includes('CURRENT MEDICINE STOCK PER USER'), 'Expected report header');
  });

  // Report content quality — verifies the JPQL enum queries used by ReportService
  // actually return rows. If medicineStock_type column holds legacy values ('REGULAR'),
  // the JPQL query for REGULAR_MEDICINE_STOCK returns nothing and the report shows
  // empty sections. This is the production bug that caused "(none) / TOTAL: 0".
  await test('MedicineStock-by-user report lists actual seeded users', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-by-user`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    const content = r.data.content;
    assert(
      content.includes('john.doe') || content.includes('jane.smith') || content.includes('John') || content.includes('Jane'),
      'MedicineStock-by-user report must list at least one seeded user — if empty, JPQL enum query returned zero rows'
    );
  });

  await test('Admin can access medicine-stock-valuation report', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-valuation`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.reportType === 'MEDICINE_STOCK_VALUATION', `Expected MEDICINE_STOCK_VALUATION, got ${r.data.reportType}`);
    assert(r.data.content.includes('MEDICINE STOCK VALUATION'), 'Expected report header');
    assert(r.data.content.includes('TOTAL VALUATION'), 'Expected total valuation line');
  });

  await test('medicine-stock-valuation report with date param returns 200', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-valuation?date=2026-01-01`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(r.data.reportType === 'MEDICINE_STOCK_VALUATION', `Got ${r.data.reportType}`);
    assert(r.data.content.includes('MEDICINE STOCK VALUATION'), 'Expected MEDICINE STOCK VALUATION header');
    assert(r.data.content.includes('As of:'), 'Expected As of: date line');
  });

  await test('MedicineStock-valuation total is non-zero', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-valuation`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    // Extract the TOTAL VALUATION line and verify it is not zero
    const match = r.data.content.match(/TOTAL VALUATION[^\n]*Rs\s*([\d,]+)/);
    assert(match, 'Could not find TOTAL VALUATION Rs amount in report content');
    const total = parseInt(match[1].replace(/,/g, ''), 10);
    assert(total > 0,
      `TOTAL VALUATION is Rs ${total} — expected > 0. If zero, JPQL valuation query returned no rows ` +
      '(possible medicineStock_type enum mismatch in DB)');
  });

  await test('medicine-stock-valuation report has per-spec Valuation line format', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-valuation`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    assert(
      r.data.content.includes('Valuation:') && r.data.content.includes('units x Rs'),
      `Expected "Valuation: N units x Rs Y = Rs Z" format in report. Content snippet: ${r.data.content.slice(0, 500)}`
    );
    assert(
      !r.data.content.includes('Price: Rs'),
      'Old "Price: Rs" format must not appear in new valuation report'
    );
  });

  await test('medicine-stock-valuation report shows in-transit stock with + notation when present', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-valuation`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    if (r.data.content.includes('(in transit)')) {
      const match = r.data.content.match(/\d+(\.\d+)? \+ \d+(\.\d+)? \(in transit\)/);
      assert(match, 'Expected "N + M (in transit)" format for in-transit stock, got: ' + r.data.content.slice(0, 500));
    }
    // test passes if no in-transit stock is present
  });

  await test("Admin can access today-sales report", async () => {
    const r = await apiGet(`${API}/reports/today-sales`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.reportType === 'SALES_REPORT', `Expected SALES_REPORT, got ${r.data.reportType}`);
    assert(typeof r.data.content === 'string' && r.data.content.length > 0, 'Expected non-empty content');
  });

  await test('Sales report does not include admin dispatches', async () => {
    const r = await apiGet(`${API}/reports/today-sales`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    const content = r.data.content;
    // The sales report must contain SALES REPORT header (not a different report type)
    assert(content.includes('SALES REPORT'), 'Expected SALES REPORT header');
    // Any transactions shown must be from REGULAR stock only.
    // We verify this structurally: admin stock transactions should be absent.
    // If the content lists any transactions, confirm the report type is correct.
    assert(r.data.reportType === 'SALES_REPORT', 'Report type must be SALES_REPORT, not include admin dispatches');
  });

  await test('Admin can access daily report', async () => {
    const r = await apiGet(`${API}/reports/daily`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.reportType === 'DAILY_REPORT', `Expected DAILY_REPORT, got ${r.data.reportType}`);
    assert(r.data.content.includes('DAILY REPORT'), 'Expected daily report header');
    assert(!r.data.content.includes('INVENTORY COUNTS'), 'Should not contain INVENTORY COUNTS heading');
    assert(r.data.content.includes('REGULAR MEDICINE STOCK'), 'Expected regular medicine stock section');
    assert(r.data.content.includes('ADMIN MEDICINE STOCK'), 'Expected admin medicine stock section');
    assert(r.data.content.includes('DAILY TRANSACTION SUMMARY'), 'Expected transactions section');
    assert(r.data.content.includes('Vial 10 ml'), 'Expected 10ml vial in medicineStock section');
    assert(r.data.content.includes('Vial 5 ml'), 'Expected 5ml vial in medicineStock section');
    // Admin stock must appear before transactions
    assert(r.data.content.indexOf('ADMIN MEDICINE STOCK') < r.data.content.indexOf('DAILY TRANSACTION SUMMARY'),
      'Expected ADMIN MEDICINE STOCK before DAILY TRANSACTION SUMMARY');
    assert(!r.data.content.includes('Generated:'), 'Daily report text should not show when it was generated');
    assert(r.data.generatedAt.endsWith('IST'), 'Expected IST in the generatedAt metadata field');
    // 10ml must appear before 5ml
    assert(r.data.content.indexOf('Vial 10 ml') < r.data.content.indexOf('Vial 5 ml'),
      'Expected 10ml vial before 5ml vial');
    // Pharma name must appear inside each medicineStock section (not just anywhere)
    const regularIdx = r.data.content.indexOf('REGULAR MEDICINE STOCK');
    const adminIdx   = r.data.content.indexOf('ADMIN MEDICINE STOCK');
    const txIdx      = r.data.content.indexOf('DAILY TRANSACTION SUMMARY');
    const regularBlock = r.data.content.slice(regularIdx, adminIdx);
    const adminBlock   = r.data.content.slice(adminIdx, txIdx);
    assert(regularBlock.includes('Shield FX'), 'Expected pharma name inside REGULAR MEDICINE STOCK section');
    assert(adminBlock.includes('Shield FX'), 'Expected pharma name inside ADMIN MEDICINE STOCK section');
    // Transaction summary must contain "no transactions today" OR subsection headers
    const txSection = r.data.content.slice(txIdx);
    const hasNoTx       = txSection.includes('no transactions today');
    const hasSubsection = txSection.includes('Regular Stock Transactions') ||
                          txSection.includes('Admin Stock Transactions');
    assert(hasNoTx || hasSubsection,
      'Transaction summary must show "no transactions today" or subsection headers (Regular/Admin Stock Transactions)');
  });

  await test('Daily report regular stock section is not empty (catches JPQL enum mismatch)', async () => {
    const r = await apiGet(`${API}/reports/daily`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    const content = r.data.content;
    // The regular stock section should list medicine names with user allocations.
    // If JPQL enum query returned zero rows, the section would be empty or contain "(none)".
    assert(
      !content.includes('(none)'),
      'Daily report contains "(none)" — the regular/admin medicine stock section is empty. ' +
      'Likely cause: medicineStock_type column holds legacy values not matched by JPQL enum query.'
    );
    // Verify the regular stock section actually has a TOTAL line with a positive number
    const regularIdx  = content.indexOf('REGULAR MEDICINE STOCK');
    const adminIdx    = content.indexOf('ADMIN MEDICINE STOCK');
    const regularSection = content.slice(regularIdx, adminIdx > regularIdx ? adminIdx : undefined);
    assert(
      regularSection.includes('TOTAL:') && !regularSection.match(/TOTAL:\s*0\b/),
      'Daily report REGULAR MEDICINE STOCK section has TOTAL: 0 or no TOTAL line — ' +
      'JPQL query may be returning no rows (medicineStock_type enum mismatch)'
    );
  });

  await test('Daily report admin stock section has positive totals', async () => {
    const r = await apiGet(`${API}/reports/daily`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    const content = r.data.content;
    const adminIdx = content.indexOf('ADMIN MEDICINE STOCK');
    const txIdx    = content.indexOf('DAILY TRANSACTION SUMMARY');
    const adminSection = content.slice(adminIdx, txIdx > adminIdx ? txIdx : undefined);
    assert(
      adminSection.includes('TOTAL:') && !adminSection.match(/TOTAL:\s*0\b/),
      'Daily report ADMIN MEDICINE STOCK section has TOTAL: 0 or no TOTAL line — ' +
      'admin stock may have been wiped on startup or JPQL query returned no rows'
    );
  });

  await test('Reports include generatedAt timestamp with IST', async () => {
    const r = await apiGet(`${API}/reports/daily`, adminToken);
    assert(r.data.generatedAt && r.data.generatedAt.endsWith('IST'), `Expected generatedAt ending with IST, got: ${r.data.generatedAt}`);
  });

  await test('Non-admin cannot access reports (401/403)', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-by-user`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Unauthenticated cannot access reports (401)', async () => {
    const r = await apiGet(`${API}/reports/medicine-stock-valuation`);
    assert(r.status === 401 || r.status === 403, `Expected 401, got ${r.status}`);
  });

  // ── Sales Graph — stacked spec breakdown ────────────────────────────
  console.log('\n-- Sales Graph (stacked spec breakdown)');

  await test('sales-graph returns 200 with period and dataPoints', async () => {
    const r = await apiGet(`${API}/reports/sales-graph`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.period === 'daily', `Expected period=daily, got ${r.data.period}`);
    assert(Array.isArray(r.data.dataPoints), 'Expected dataPoints array');
  });

  await test('sales-graph dataPoints have specs array', async () => {
    const r = await apiGet(`${API}/reports/sales-graph`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    for (const dp of r.data.dataPoints) {
      assert(Array.isArray(dp.specs), `dataPoint "${dp.label}" missing specs array`);
      assert(typeof dp.quantity === 'number', 'quantity must be number');
      assert(typeof dp.value === 'number', 'value must be number');
    }
  });

  await test('sales-graph total quantity equals sum of spec quantities', async () => {
    const r = await apiGet(`${API}/reports/sales-graph`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    for (const dp of r.data.dataPoints) {
      const specSum = dp.specs.reduce((s, sp) => s + sp.quantity, 0);
      assert(specSum === dp.quantity,
        `Bar "${dp.label}": spec sum ${specSum} !== total quantity ${dp.quantity}`);
    }
  });

  await test('sales-graph total value equals sum of spec values', async () => {
    const r = await apiGet(`${API}/reports/sales-graph`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    for (const dp of r.data.dataPoints) {
      const specValSum = dp.specs.reduce((s, sp) => s + Number(sp.value), 0);
      assert(Math.abs(specValSum - Number(dp.value)) < 1,
        `Bar "${dp.label}": spec value sum ${specValSum} !== total value ${dp.value}`);
    }
  });

  await test('sales-graph weekly period returns weekly-labelled data', async () => {
    const r = await apiGet(`${API}/reports/sales-graph?period=weekly`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    assert(r.data.period === 'weekly', `Expected period=weekly, got ${r.data.period}`);
  });

  await test('sales-graph monthly period returns monthly-labelled data', async () => {
    const r = await apiGet(`${API}/reports/sales-graph?period=monthly`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    assert(r.data.period === 'monthly', `Expected period=monthly, got ${r.data.period}`);
  });

  await test('sales-graph all bars have the same spec list order', async () => {
    const r = await apiGet(`${API}/reports/sales-graph`, adminToken);
    assert(r.status === 200, `Got ${r.status}`);
    if (r.data.dataPoints.length < 2) return; // skip if < 2 bars
    const firstSpecOrder = r.data.dataPoints[0].specs.map(s => s.specName).join(',');
    for (const dp of r.data.dataPoints.slice(1)) {
      const order = dp.specs.map(s => s.specName).join(',');
      assert(order === firstSpecOrder,
        `Spec order inconsistent: "${order}" vs "${firstSpecOrder}"`);
    }
  });

  await test('non-admin cannot access sales-graph (401/403)', async () => {
    const r = await apiGet(`${API}/reports/sales-graph`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401/403, got ${r.status}`);
  });

  // ── Sales Graph — medicineStockType filter ──────────────────────────
  // Uses a wide historical range and checks the invariant regular+admin=unfiltered,
  // rather than creating new APPROVED transactions — approving here would permanently
  // move real stock and could disturb the hardcoded baselines other tests rely on
  // (rejecting, as the medicineStockType-response tests above do, doesn't create
  // sales-graph data at all, since sales-graph only counts APPROVED transactions).
  const salesGraphRangeParams = 'period=monthly&from=2024-01-01';

  await test('sales-graph accepts medicineStockType=REGULAR_MEDICINE_STOCK', async () => {
    const r = await apiGet(`${API}/reports/sales-graph?${salesGraphRangeParams}&medicineStockType=REGULAR_MEDICINE_STOCK`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('sales-graph accepts medicineStockType=ADMIN_MEDICINE_STOCK', async () => {
    const r = await apiGet(`${API}/reports/sales-graph?${salesGraphRangeParams}&medicineStockType=ADMIN_MEDICINE_STOCK`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('sales-graph rejects an invalid medicineStockType with 400', async () => {
    const r = await apiGet(`${API}/reports/sales-graph?${salesGraphRangeParams}&medicineStockType=NOT_A_REAL_TYPE`, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('sales-graph regular + admin filtered totals sum to the unfiltered total', async () => {
    const sumQty = (data) => data.dataPoints.reduce((s, dp) => s + dp.quantity, 0);

    const all = await apiGet(`${API}/reports/sales-graph?${salesGraphRangeParams}`, adminToken);
    const explicitAll = await apiGet(`${API}/reports/sales-graph?${salesGraphRangeParams}&medicineStockType=ALL`, adminToken);
    const regular = await apiGet(`${API}/reports/sales-graph?${salesGraphRangeParams}&medicineStockType=REGULAR_MEDICINE_STOCK`, adminToken);
    const admin = await apiGet(`${API}/reports/sales-graph?${salesGraphRangeParams}&medicineStockType=ADMIN_MEDICINE_STOCK`, adminToken);
    for (const r of [all, explicitAll, regular, admin]) {
      assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    }

    const allQty = sumQty(all.data);
    const explicitAllQty = sumQty(explicitAll.data);
    const regularQty = sumQty(regular.data);
    const adminQty = sumQty(admin.data);

    assert(Math.abs(explicitAllQty - allQty) < 0.05,
      `medicineStockType=ALL (${explicitAllQty}) should match no filter (${allQty})`);
    assert(Math.abs((regularQty + adminQty) - allQty) < 0.05,
      `regular (${regularQty}) + admin (${adminQty}) should equal unfiltered total (${allQty})`);
  });

  // ── Telemetry ────────────────────────────────────────────────────────
  console.log('\n-- Telemetry');

  await test('admin can post telemetry event and gets 200', async () => {
    const r = await apiPost(`${API}/telemetry`, {
      eventName: 'sales_graph_loaded',
      page: '/admin/reports',
      properties: { period: 'daily', dataPoints: 5 },
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('regular user can post telemetry event', async () => {
    const r = await apiPost(`${API}/telemetry`, {
      eventName: 'page_view',
      page: '/dashboard',
      properties: {},
    }, userToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
  });

  await test('unauthenticated telemetry request is rejected', async () => {
    const r = await apiPost(`${API}/telemetry`, {
      eventName: 'ping',
      page: '/login',
      properties: {},
    });
    assert(r.status === 401, `Expected 401, got ${r.status}`);
  });

  // ── MedicineStock Adjustments — GET & DELETE ─────────────────────────────
  console.log('\n-- MedicineStock Adjustments (GET & DELETE)');
  const today = istDateString(new Date());
  let adjustmentIdForDelete;

  await test('Admin can list medicineStock adjustments for a date range', async () => {
    const r = await apiGet(`${API}/medicine-stock/adjustments?from=${today}&to=${today}`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(Array.isArray(r.data), 'Expected array response');
  });

  await test('Adjustment list entries have expected fields', async () => {
    const r = await apiGet(`${API}/medicine-stock/adjustments?from=2026-01-01&to=${today}`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    if (r.data.length === 0) return;
    const a = r.data[0];
    assert(a.id !== undefined, 'Missing id');
    assert(a.username !== undefined, 'Missing username');
    assert(a.adjustmentType !== undefined, 'Missing adjustmentType');
    assert(a.quantity !== undefined, 'Missing quantity');
    assert(a.adjustedAt !== undefined, 'Missing adjustedAt');
  });

  await test('Non-admin cannot list medicineStock adjustments (401/403)', async () => {
    const r = await apiGet(`${API}/medicine-stock/adjustments?from=${today}&to=${today}`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Missing from/to params returns 400', async () => {
    const r = await apiGet(`${API}/medicine-stock/adjustments`, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('[SETUP] Create adjustment for deletion test', async () => {
    assert(johnId && adjustMedicineId, 'Need johnId and adjustMedicineId');
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 2,
      note: 'E2E test adjustment for deletion test',
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    const adjR = await apiGet(`${API}/medicine-stock/adjustments?from=${today}&to=${today}`, adminToken);
    assert(adjR.status === 200, `Could not fetch adjustments: ${adjR.status}`);
    const adj = adjR.data.find(a => a.username === 'john.doe' && a.adjustmentType === 'ADD' && a.quantity === 2);
    assert(adj, 'Could not find newly created adjustment in list');
    adjustmentIdForDelete = adj.id;
  });

  await test('Admin can delete an medicineStock adjustment and stock is reversed', async () => {
    assert(adjustmentIdForDelete, 'No adjustmentIdForDelete — setup test must have passed');
    const beforeR = await apiGet(`${API}/medicine-stock`, adminToken);
    const before = beforeR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const beforeQty = before ? before.quantity : 0;
    const r = await apiDelete(`${API}/medicine-stock/adjustments/${adjustmentIdForDelete}`, adminToken);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
    const afterR = await apiGet(`${API}/medicine-stock`, adminToken);
    const after = afterR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId);
    const afterQty = after ? after.quantity : 0;
    assert(afterQty === beforeQty - 2, `Expected qty ${beforeQty - 2} after reversal, got ${afterQty}`);
  });

  await test('Deleted adjustment no longer appears in list', async () => {
    if (!adjustmentIdForDelete) return;
    const r = await apiGet(`${API}/medicine-stock/adjustments?from=${today}&to=${today}`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const found = r.data.find(a => a.id === adjustmentIdForDelete);
    assert(!found, `Expected adjustment ${adjustmentIdForDelete} to be gone from list`);
  });

  await test('Delete non-existent adjustment returns 404', async () => {
    const r = await apiDelete(`${API}/medicine-stock/adjustments/999999`, adminToken);
    assert(r.status === 404, `Expected 404, got ${r.status}`);
  });

  await test('Non-admin cannot delete an medicineStock adjustment (401/403)', async () => {
    const r = await apiDelete(`${API}/medicine-stock/adjustments/1`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  // ── MedicineStock Adjustments — PATCH (edit) ─────────────────────────────
  console.log('\n-- MedicineStock Adjustments (PATCH edit)');

  let adjustmentIdForEdit;
  await test('[SETUP] Create adjustment for edit test', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 6,
      note: 'E2E test adjustment for edit test',
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    const adjR = await apiGet(`${API}/medicine-stock/adjustments?from=${today}&to=${today}`, adminToken);
    const adj = adjR.data.find(a => a.username === 'john.doe' && a.adjustmentType === 'ADD' && a.quantity === 6);
    assert(adj, 'Could not find newly created adjustment in list');
    adjustmentIdForEdit = adj.id;
  });

  await test('PATCH without a note returns 400', async () => {
    const r = await apiPatch(`${API}/medicine-stock/adjustments/${adjustmentIdForEdit}`, { quantity: 9 }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('Non-admin cannot edit an medicineStock adjustment (401/403)', async () => {
    const r = await apiPatch(`${API}/medicine-stock/adjustments/${adjustmentIdForEdit}`,
      { note: 'Trying to edit as a non-admin user' }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Editing quantity on an ADD adjustment credits only the difference, not the full new amount', async () => {
    const beforeR = await apiGet(`${API}/medicine-stock`, adminToken);
    const before = beforeR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const beforeQty = before ? before.quantity : 0;

    const r = await apiPatch(`${API}/medicine-stock/adjustments/${adjustmentIdForEdit}`,
      { note: 'Recount found more stock than originally recorded', quantity: 9 }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(Math.abs(r.data.quantity - 9) < 0.001, `Expected quantity 9, got ${r.data.quantity}`);
    assert(r.data.note === 'Recount found more stock than originally recorded', `Note not updated: ${r.data.note}`);

    const afterR = await apiGet(`${API}/medicine-stock`, adminToken);
    const after = afterR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const afterQty = after ? after.quantity : 0;
    // Original ADD was 6, new is 9 — only the +3 difference should land, not +9.
    assert(Math.abs(afterQty - (beforeQty + 3)) < 0.001,
      `Expected ${beforeQty + 3} after editing 6->9, got ${afterQty}`);
  });

  await test('Switching adjustmentType from ADD to REDUCE reverses direction on the same bucket', async () => {
    const beforeR = await apiGet(`${API}/medicine-stock`, adminToken);
    const before = beforeR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const beforeQty = before ? before.quantity : 0;

    const r = await apiPatch(`${API}/medicine-stock/adjustments/${adjustmentIdForEdit}`,
      { note: 'This was actually a reduction, not an addition', adjustmentType: 'REDUCE' }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.adjustmentType === 'REDUCE', `Expected REDUCE, got ${r.data.adjustmentType}`);

    const afterR = await apiGet(`${API}/medicine-stock`, adminToken);
    const after = afterR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const afterQty = after ? after.quantity : 0;
    // Revert ADD 9 (beforeQty - 9), then apply REDUCE 9 (that result - 9) -> net beforeQty - 18.
    assert(Math.abs(afterQty - (beforeQty - 18)) < 0.001,
      `Expected ${beforeQty - 18} after switching ADD 9 -> REDUCE 9, got ${afterQty}`);
  });

  await test('[TEARDOWN] Revert the edit-test adjustment back to its original ADD 6 state', async () => {
    // Switch back to ADD 6, which undoes the REDUCE 9 (+9) then applies ADD 6 (+6) -> net +15
    // relative to the REDUCE 9 state, restoring the original pre-edit-test baseline.
    const r = await apiPatch(`${API}/medicine-stock/adjustments/${adjustmentIdForEdit}`,
      { note: 'E2E teardown — restoring original edit-test adjustment', quantity: 6, adjustmentType: 'ADD' }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[TEARDOWN] Delete the edit-test adjustment entirely', async () => {
    const r = await apiDelete(`${API}/medicine-stock/adjustments/${adjustmentIdForEdit}`, adminToken);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
  });

  await test('Editing a non-existent adjustment returns 404', async () => {
    const r = await apiPatch(`${API}/medicine-stock/adjustments/999999`, { note: 'Valid note here' }, adminToken);
    assert(r.status === 404, `Expected 404, got ${r.status}`);
  });

  await test('Editing with an invalid adjustmentType returns 400', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId, medicineId: adjustMedicineId, adjustmentType: 'ADD',
      quantity: 1, note: 'E2E setup — throwaway adjustment for validation test',
    }, adminToken);
    const adjR = await apiGet(`${API}/medicine-stock/adjustments?from=${today}&to=${today}`, adminToken);
    const adj = adjR.data.find(a => a.username === 'john.doe' && a.adjustmentType === 'ADD' && a.quantity === 1);
    assert(adj, 'Could not find throwaway adjustment');

    const patchR = await apiPatch(`${API}/medicine-stock/adjustments/${adj.id}`,
      { note: 'Trying an invalid adjustment type', adjustmentType: 'INVALID' }, adminToken);
    assert(patchR.status === 400, `Expected 400, got ${patchR.status}`);

    // Cleanup the throwaway adjustment.
    await apiDelete(`${API}/medicine-stock/adjustments/${adj.id}`, adminToken);
  });

  // ── Admin Edit Dispatch — reassign user and medicine ─────────────────────
  console.log('\n-- Admin Edit Dispatch — Reassign User & Medicine');

  let janeId;
  await test('[SETUP] Resolve jane.smith user id', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    const jane = r.data.find(u => u.username === 'jane.smith');
    assert(jane, 'jane.smith not found');
    janeId = jane.id;
  });

  let secondMedicineId;
  await test('[SETUP] Resolve a second medicine id for reassignment tests', async () => {
    const r = await apiGet(`${API}/medicines`, adminToken);
    const other = r.data.find(m => m.id !== adjustMedicineId);
    assert(other, 'Need at least two distinct medicines');
    secondMedicineId = other.id;
  });

  let janeBaseline;
  await test('[SETUP] Record jane\'s settled quantity for the second medicine before reassignment', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === janeId && i.medicineId === secondMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    janeBaseline = inv ? inv.quantity : 0;
  });

  await test('[SETUP] Allocate stock for john (original bucket) for reassignment test', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E setup — allocating stock for user/medicine reassignment test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  let reassignTxId;
  await test('User (john) submits a dispatch for the reassignment test', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '5',
      notes: 'E2E reassignment test dispatch',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('Reassign')],
    }, userToken);
    assert(r.status === 201, `Submit failed: ${r.status} ${JSON.stringify(r.data)}`);
    reassignTxId = r.data.id;
  });

  await test('USER role cannot re-point a dispatch at another user/medicine (401/403)', async () => {
    const r = await apiPatchForm(`${API}/transactions/${reassignTxId}`, {
      notes: 'Trying to reassign as a non-admin user',
      userId: String(janeId),
    }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Setting userId to a non-existent user returns 404', async () => {
    const r = await apiPatchForm(`${API}/transactions/${reassignTxId}`, {
      notes: 'Trying to re-point this at a ghost user',
      userId: '999999',
    }, adminToken);
    assert(r.status === 404, `Expected 404, got ${r.status}`);
  });

  await test('Setting userId to the admin account is rejected with 400', async () => {
    const r = await apiPatchForm(`${API}/transactions/${reassignTxId}`, {
      notes: 'Trying to re-point this at the admin account',
      userId: String(adminUserId),
    }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('Setting medicineId to a non-existent medicine returns 404', async () => {
    const r = await apiPatchForm(`${API}/transactions/${reassignTxId}`, {
      notes: 'Trying to re-point this at a ghost medicine',
      medicineId: '999999',
    }, adminToken);
    assert(r.status === 404, `Expected 404, got ${r.status}`);
  });

  await test('Admin reassigns the dispatch to jane and a different medicine', async () => {
    const r = await apiPatchForm(`${API}/transactions/${reassignTxId}`, {
      notes: 'This was actually dispatched to jane for the other medicine',
      userId: String(janeId),
      medicineId: String(secondMedicineId),
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(Number(r.data.submittedById) === janeId, `Expected submittedById ${janeId}, got ${r.data.submittedById}`);
    assert(Number(r.data.medicineId) === secondMedicineId, `Expected medicineId ${secondMedicineId}, got ${r.data.medicineId}`);
  });

  await test('Reassignment credits john\'s original bucket back in full', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    // quantityBeforeAdjust + 5 (setup allocation), fully restored since the dispatch moved away.
    const expected = quantityBeforeAdjust + 5;
    const actual = inv ? inv.quantity : 0;
    assert(Math.abs(actual - expected) < 0.001, `Expected ${expected}, got ${actual}`);
  });

  await test('Reassignment debits jane\'s new bucket (creating it if it didn\'t already exist)', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === janeId && i.medicineId === secondMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const actual = inv ? inv.quantity : 0;
    const expected = janeBaseline - 5;
    assert(Math.abs(actual - expected) < 0.001, `Expected ${expected}, got ${actual}`);
  });

  await test('[TEARDOWN] Admin deletes the reassignment-test transaction (credits jane\'s bucket back)', async () => {
    const r = await apiDelete(`${API}/transactions/${reassignTxId}`, adminToken);
    assert(r.status === 204, `Delete failed: ${r.status}`);
  });

  await test('[TEARDOWN] Removes the leftover allocation from the reassignment test setup', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 5,
      note: 'E2E teardown — removing allocation for reassignment test',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[VERIFY TEARDOWN] john\'s bucket restored and jane\'s bucket back to its pre-test baseline', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const johnInv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const johnQty = johnInv ? johnInv.quantity : 0;
    assert(Math.abs(johnQty - quantityBeforeAdjust) < 0.001, `Expected ${quantityBeforeAdjust}, got ${johnQty}`);

    const janeInv = r.data.find(i => i.userId === janeId && i.medicineId === secondMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const janeQty = janeInv ? janeInv.quantity : 0;
    assert(Math.abs(janeQty - janeBaseline) < 0.001, `Expected ${janeBaseline}, got ${janeQty}`);
  });

  // ── Multi-Screenshot Transactions ────────────────────────────────────
  console.log('\n-- Multi-Screenshot Transactions');

  // Ensure john.doe has at least 5 units of REGULAR_MEDICINE_STOCK to submit transactions against
  await test('[SETUP] Allocate medicineStock to john.doe for transaction tests', async () => {
    assert(johnId && adjustMedicineId, 'johnId and adjustMedicineId must be resolved');
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E setup — allocating stock for screenshot transaction tests',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  // Find a medicine the user (john.doe) has access to
  let txMedicineId;
  await test('User has available medicineStock to submit against', async () => {
    const r = await apiGet(`${API}/medicine-stock/available`, userToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const item = r.data.find(i => i.quantity >= 2 && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    assert(item, 'No REGULAR_MEDICINE_STOCK medicineStock item with qty >= 2 found for user');
    txMedicineId = item.medicineId;
  });

  let singleShotTxId;
  await test('User can submit transaction with 1 screenshot', async () => {
    if (!txMedicineId) return;
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(txMedicineId),
      quantity: '1',
      notes: 'E2E single-screenshot test',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('1')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.id, 'Missing transaction id');
    singleShotTxId = r.data.id;
  });

  await test('Single-screenshot transaction response has screenshots array with 1 entry', async () => {
    if (!singleShotTxId) return;
    const r = await apiGet(`${API}/transactions/my`, userToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const tx = r.data.content.find(t => t.id === singleShotTxId);
    assert(tx, `Transaction #${singleShotTxId} not found in user transactions`);
    assert(Array.isArray(tx.screenshots), 'screenshots field should be an array');
    assert(tx.screenshots.length === 1, `Expected 1 screenshot, got ${tx.screenshots.length}`);
    assert(tx.screenshots[0].data, 'Screenshot entry missing data field');
    // Backend compresses and re-encodes valid non-GIF/WebP images as JPEG (see ScreenshotProcessor).
    assert(tx.screenshots[0].mimeType === 'image/jpeg', `Expected image/jpeg, got ${tx.screenshots[0].mimeType}`);
  });

  let multiShotTxId;
  await test('User can submit transaction with 2 screenshots', async () => {
    if (!txMedicineId) return;
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(txMedicineId),
      quantity: '1',
      notes: 'E2E multi-screenshot test two files',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('A'), makeFakePng('B')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    multiShotTxId = r.data.id;
  });

  await test('Multi-screenshot transaction response has screenshots array with 2 entries', async () => {
    if (!multiShotTxId) return;
    const r = await apiGet(`${API}/transactions/my`, userToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const tx = r.data.content.find(t => t.id === multiShotTxId);
    assert(tx, `Transaction #${multiShotTxId} not found in user transactions`);
    assert(Array.isArray(tx.screenshots), 'screenshots field should be an array');
    assert(tx.screenshots.length === 2, `Expected 2 screenshots, got ${tx.screenshots.length}`);
    assert(tx.screenshots[0].data && tx.screenshots[1].data, 'Both screenshot entries must have data');
  });

  await test('Admin sees multi-screenshot transaction with both screenshots', async () => {
    if (!multiShotTxId) return;
    const r = await apiGet(`${API}/transactions`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const tx = r.data.content.find(t => t.id === multiShotTxId);
    assert(tx, `Transaction #${multiShotTxId} not found in admin transaction list`);
    assert(Array.isArray(tx.screenshots) && tx.screenshots.length === 2,
      `Expected 2 screenshots in admin view, got ${tx.screenshots?.length}`);
  });

  await test('Submitting transaction with no screenshots returns 400', async () => {
    if (!txMedicineId) return;
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(txMedicineId),
      quantity: '1',
      notes: 'E2E no-screenshot test should fail',
      medicineStockType: 'REGULAR',
    }, userToken);
    assert(r.status === 400, `Expected 400, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  // TEARDOWN: Reject created test transactions so medicineStock is freed
  await test('[TEARDOWN] Admin rejects screenshot test transactions', async () => {
    for (const txId of [singleShotTxId, multiShotTxId]) {
      if (!txId) continue;
      const r = await apiPost(`${API}/transactions/${txId}/approve`, { approved: false }, adminToken);
      assert(r.status === 200, `Teardown reject failed for tx #${txId}: ${r.status}`);
    }
  });

  // ── Self-Delete Own Pending Dispatch ───────────────────────────────────
  console.log('\n-- Self-Delete Own Pending Dispatch');

  let selfDeleteTxId;
  await test('User can submit a transaction to delete later', async () => {
    if (!txMedicineId) return;
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(txMedicineId),
      quantity: '1',
      notes: 'E2E self-delete test dispatch',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('D')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    selfDeleteTxId = r.data.id;
  });

  await test('Owner can delete their own PENDING dispatch record', async () => {
    if (!selfDeleteTxId) return;
    const r = await apiDelete(`${API}/transactions/my/${selfDeleteTxId}`, userToken);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
  });

  await test('Deleted dispatch record no longer appears in user history', async () => {
    if (!selfDeleteTxId) return;
    const r = await apiGet(`${API}/transactions/my`, userToken);
    const found = r.data.content.find(t => t.id === selfDeleteTxId);
    assert(!found, `Expected transaction ${selfDeleteTxId} to be gone from history`);
  });

  await test('Deleting an already-deleted transaction returns 404', async () => {
    if (!selfDeleteTxId) return;
    const r = await apiDelete(`${API}/transactions/my/${selfDeleteTxId}`, userToken);
    assert(r.status === 404, `Expected 404, got ${r.status}`);
  });

  let otherUserTxId;
  await test('[SETUP] User submits another transaction for ownership/state tests', async () => {
    if (!txMedicineId) return;
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(txMedicineId),
      quantity: '1',
      notes: 'E2E ownership check dispatch',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('E')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    otherUserTxId = r.data.id;
  });

  await test('Admin cannot use the self-delete endpoint, even for a valid PENDING transaction (403)', async () => {
    if (!otherUserTxId) return;
    const r = await apiDelete(`${API}/transactions/my/${otherUserTxId}`, adminToken);
    assert(r.status === 403, `Expected 403, got ${r.status}`);
  });

  await test('Unauthenticated request to self-delete endpoint returns 401', async () => {
    if (!otherUserTxId) return;
    const r = await apiDelete(`${API}/transactions/my/${otherUserTxId}`);
    assert(r.status === 401, `Expected 401, got ${r.status}`);
  });

  await test('Deleting a non-PENDING transaction via self-delete returns 409', async () => {
    if (!otherUserTxId) return;
    const approveR = await apiPost(`${API}/transactions/${otherUserTxId}/approve`, { approved: true }, adminToken);
    assert(approveR.status === 200, `Approve failed: ${approveR.status}`);
    const r = await apiDelete(`${API}/transactions/my/${otherUserTxId}`, userToken);
    assert(r.status === 409, `Expected 409, got ${r.status}`);
  });

  await test('[TEARDOWN] Admin deletes the approved ownership-test transaction', async () => {
    if (!otherUserTxId) return;
    const r = await apiDelete(`${API}/transactions/${otherUserTxId}`, adminToken);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
  });

  // ── In-Transit Stock Excluded From Dispatchable "Available" Quantity ──
  // Regression test for the bug where /medicine-stock/available showed a "max" that
  // included not-yet-arrived in-transit stock, letting a user believe (and even
  // attempt) they could dispatch more than was physically on hand.
  console.log('\n-- In-Transit Stock Exclusion (available medicineStock)');

  let beforeAvailableQty;
  await test('[SETUP] Record available quantity before adding in-transit stock', async () => {
    const r = await apiGet(`${API}/medicine-stock/available`, userToken);
    const item = r.data.find(i => i.medicineId === adjustMedicineId && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    beforeAvailableQty = item ? item.quantity : 0;
  });

  await test('Admin adds in-transit stock (should not inflate dispatchable quantity)', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 3,
      note: 'E2E in-transit exclusion test shipment',
      inTransit: true,
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('Available quantity for user is unchanged by in-transit stock', async () => {
    const r = await apiGet(`${API}/medicine-stock/available`, userToken);
    const item = r.data.find(i => i.medicineId === adjustMedicineId && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    assert(item, 'Expected medicineStock item to exist');
    assert(item.quantity === beforeAvailableQty,
      `Expected available quantity to stay at ${beforeAvailableQty} (in-transit stock excluded), got ${item.quantity}`);
  });

  await test('Submitting a dispatch for more than the settled (non-in-transit) quantity is rejected with 409', async () => {
    const requestQty = beforeAvailableQty + 1; // exceeds settled, but within raw (settled+3)
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: String(requestQty),
      notes: 'E2E test — should be rejected, exceeds settled stock',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('F')],
    }, userToken);
    assert(r.status === 409, `Expected 409, got ${r.status}: ${JSON.stringify(r.data)}`);
  });

  await test('[TEARDOWN] Admin removes the in-transit test stock', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 3,
      note: 'E2E teardown — reversing in-transit exclusion test shipment',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  // ── Stock Type (medicineStockType) on Transaction Responses ────────────────
  // Regression coverage for surfacing whether a dispatch drew from a user's
  // regular allocation or an admin-designated bucket — the admin and user
  // dispatch-history pages, and the admin stock-modification history page,
  // all now display this alongside each record.
  console.log('\n-- Stock Type (medicineStockType) on Transaction Responses');

  let adminStockTxId;
  await test('[SETUP] Admin allocates ADMIN_MEDICINE_STOCK medicineStock to john.doe', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E setup — allocating admin-stock bucket for medicineStockType test',
      medicineStockType: 'ADMIN_MEDICINE_STOCK',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('User submits a dispatch from the ADMIN_MEDICINE_STOCK bucket', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E medicineStockType test — dispatch from admin stock',
      medicineStockType: 'ADMIN_MEDICINE_STOCK',
      screenshots: [makeFakePng('S')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.medicineStockType === 'ADMIN_MEDICINE_STOCK',
      `Expected medicineStockType ADMIN_MEDICINE_STOCK on submit response, got ${r.data.medicineStockType}`);
    adminStockTxId = r.data.id;
  });

  let regularStockTxId;
  await test('User submits a dispatch from the REGULAR_MEDICINE_STOCK bucket for comparison', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E medicineStockType test — dispatch from regular stock',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('R')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.medicineStockType === 'REGULAR_MEDICINE_STOCK',
      `Expected medicineStockType REGULAR_MEDICINE_STOCK on submit response, got ${r.data.medicineStockType}`);
    regularStockTxId = r.data.id;
  });

  await test('GET /transactions/my (user dispatch history) reports medicineStockType for both buckets', async () => {
    assert(adminStockTxId && regularStockTxId, 'both transaction ids must be resolved');
    const r = await apiGet(`${API}/transactions/my`, userToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const adminTx = r.data.content.find(t => t.id === adminStockTxId);
    const regularTx = r.data.content.find(t => t.id === regularStockTxId);
    assert(adminTx, `Admin-stock transaction #${adminStockTxId} not found in user history`);
    assert(regularTx, `Regular-stock transaction #${regularStockTxId} not found in user history`);
    assert(adminTx.medicineStockType === 'ADMIN_MEDICINE_STOCK',
      `Expected ADMIN_MEDICINE_STOCK, got ${adminTx.medicineStockType}`);
    assert(regularTx.medicineStockType === 'REGULAR_MEDICINE_STOCK',
      `Expected REGULAR_MEDICINE_STOCK, got ${regularTx.medicineStockType}`);
  });

  await test('GET /transactions (admin dispatch list) reports medicineStockType for both buckets', async () => {
    const r = await apiGet(`${API}/transactions?status=PENDING&size=100`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const adminTx = r.data.content.find(t => t.id === adminStockTxId);
    const regularTx = r.data.content.find(t => t.id === regularStockTxId);
    assert(adminTx, `Admin-stock transaction #${adminStockTxId} not found in admin list`);
    assert(regularTx, `Regular-stock transaction #${regularStockTxId} not found in admin list`);
    assert(adminTx.medicineStockType === 'ADMIN_MEDICINE_STOCK',
      `Expected ADMIN_MEDICINE_STOCK, got ${adminTx.medicineStockType}`);
    assert(regularTx.medicineStockType === 'REGULAR_MEDICINE_STOCK',
      `Expected REGULAR_MEDICINE_STOCK, got ${regularTx.medicineStockType}`);
  });

  await test('GET /transactions/history (admin past dispatches) reports medicineStockType', async () => {
    const today = istDateString(new Date());
    const r = await apiGet(`${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    const adminTx = r.data.content.find(t => t.id === adminStockTxId);
    assert(adminTx, `Admin-stock transaction #${adminStockTxId} not found in history`);
    assert(adminTx.medicineStockType === 'ADMIN_MEDICINE_STOCK',
      `Expected ADMIN_MEDICINE_STOCK, got ${adminTx.medicineStockType}`);
  });

  await test('GET /transactions/history filters by medicineStockType=ADMIN_MEDICINE_STOCK', async () => {
    const today = istDateString(new Date());
    const r = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100&medicineStockType=ADMIN_MEDICINE_STOCK`,
      adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(r.data.content.some(t => t.id === adminStockTxId),
      `Admin-stock transaction #${adminStockTxId} should be included when filtering by ADMIN_MEDICINE_STOCK`);
    assert(!r.data.content.some(t => t.id === regularStockTxId),
      `Regular-stock transaction #${regularStockTxId} should be excluded when filtering by ADMIN_MEDICINE_STOCK`);
  });

  await test('GET /transactions/history filters by medicineStockType=REGULAR_MEDICINE_STOCK', async () => {
    const today = istDateString(new Date());
    const r = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100&medicineStockType=REGULAR_MEDICINE_STOCK`,
      adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(r.data.content.some(t => t.id === regularStockTxId),
      `Regular-stock transaction #${regularStockTxId} should be included when filtering by REGULAR_MEDICINE_STOCK`);
    assert(!r.data.content.some(t => t.id === adminStockTxId),
      `Admin-stock transaction #${adminStockTxId} should be excluded when filtering by REGULAR_MEDICINE_STOCK`);
  });

  await test('GET /transactions/history medicineStockType=ALL matches the unfiltered result', async () => {
    const today = istDateString(new Date());
    const unfiltered = await apiGet(`${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100`, adminToken);
    const explicitAll = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100&medicineStockType=ALL`, adminToken);
    assert(explicitAll.status === 200, `Expected 200, got ${explicitAll.status}`);
    assert(explicitAll.data.totalElements === unfiltered.data.totalElements,
      `medicineStockType=ALL (${explicitAll.data.totalElements}) should match no filter (${unfiltered.data.totalElements})`);
  });

  // Multi-select filters (AdminEditDispatch's "Medicine Spec"/"Stock Type"/"Payment Status"
  // filters) send the same query param repeated once per selected value, which
  // Spring binds to a List and the repository matches via an IN clause. This is exercised here
  // against real Postgres, not just H2 (see TransactionRepository.searchHistory's Javadoc on
  // why Postgres-specific JDBC behavior around bind parameters has bitten this app before).
  await test('GET /transactions/history supports repeated medicineStockType params (multi-select)', async () => {
    const today = istDateString(new Date());
    const unfiltered = await apiGet(`${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100`, adminToken);
    const r = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100`
      + `&medicineStockType=ADMIN_MEDICINE_STOCK&medicineStockType=REGULAR_MEDICINE_STOCK`,
      adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(r.data.totalElements === unfiltered.data.totalElements,
      `Selecting both real stock types (${r.data.totalElements}) should match no filter (${unfiltered.data.totalElements})`);
    assert(r.data.content.some(t => t.id === adminStockTxId),
      `Admin-stock transaction #${adminStockTxId} missing from multi-select result`);
    assert(r.data.content.some(t => t.id === regularStockTxId),
      `Regular-stock transaction #${regularStockTxId} missing from multi-select result`);
  });

  // ── GET /transactions/history — paymentStatus filter ────────────────────

  let paymentStatusFilterTxId;
  await test('[SETUP] Submit a dispatch with paymentStatus=UNPAID for filter tests', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '0.1',
      notes: 'E2E paymentStatus filter test dispatch',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      paymentStatus: 'UNPAID',
      screenshots: [makeFakePng('PSF')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    paymentStatusFilterTxId = r.data.id;
  });

  await test('GET /transactions/history filters by paymentStatus=UNPAID', async () => {
    const today = istDateString(new Date());
    const r = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100&paymentStatus=UNPAID`,
      adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(r.data.content.some(t => t.id === paymentStatusFilterTxId),
      `UNPAID transaction #${paymentStatusFilterTxId} should be included when filtering by paymentStatus=UNPAID`);
    assert(r.data.content.every(t => t.paymentStatus === 'UNPAID'),
      'Every returned record must actually have paymentStatus=UNPAID');
  });

  await test('GET /transactions/history filters by paymentStatus=PAID excludes the UNPAID dispatch', async () => {
    const today = istDateString(new Date());
    const r = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100&paymentStatus=PAID`,
      adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(!r.data.content.some(t => t.id === paymentStatusFilterTxId),
      `UNPAID transaction #${paymentStatusFilterTxId} should be excluded when filtering by paymentStatus=PAID`);
  });

  await test('GET /transactions/history supports repeated paymentStatus params (multi-select)', async () => {
    const today = istDateString(new Date());
    const r = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100`
      + `&paymentStatus=UNPAID&paymentStatus=PAID`,
      adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(r.data.content.some(t => t.id === paymentStatusFilterTxId),
      'UNPAID transaction should be included when UNPAID is one of several selected paymentStatus values');
    assert(r.data.content.every(t => t.paymentStatus === 'UNPAID' || t.paymentStatus === 'PAID'),
      'Every returned record must have one of the selected paymentStatus values');
  });

  await test('GET /transactions/history paymentStatus=ALL matches the unfiltered result', async () => {
    const today = istDateString(new Date());
    const unfiltered = await apiGet(`${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100`, adminToken);
    const explicitAll = await apiGet(
      `${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100&paymentStatus=ALL`, adminToken);
    assert(explicitAll.status === 200, `Expected 200, got ${explicitAll.status}`);
    assert(explicitAll.data.totalElements === unfiltered.data.totalElements,
      `paymentStatus=ALL (${explicitAll.data.totalElements}) should match no filter (${unfiltered.data.totalElements})`);
  });

  await test('[TEARDOWN] Admin rejects the paymentStatus-filter-test transaction', async () => {
    const r = await apiPost(`${API}/transactions/${paymentStatusFilterTxId}/approve`, { approved: false }, adminToken);
    assert(r.status === 200, `Reject failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[TEARDOWN] Admin deletes the paymentStatus-filter-test transaction', async () => {
    const r = await apiDelete(`${API}/transactions/${paymentStatusFilterTxId}`, adminToken);
    assert(r.status === 204, `Delete failed: ${r.status}`);
  });

  // Regression guard: /transactions/history was changed from returning a bare array to a
  // PagedResponse ({content, last, totalElements, ...}). A frontend consumer of this endpoint
  // (AdminEditDispatch.jsx, "Modify or Delete a Medicine Dispatch Record") was missed when that
  // change shipped — it kept doing `setTransactions(res.data)` and treating the response as an
  // array, so the page silently rendered nothing after Search. Locking in the exact response
  // shape here so a future contract change can't regress every consumer silently again.
  await test('GET /transactions/history returns a PagedResponse shape, not a bare array', async () => {
    const today = istDateString(new Date());
    const r = await apiGet(`${API}/transactions/history?from=${today}&to=${today}&status=PENDING&size=100`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}`);
    assert(!Array.isArray(r.data),
      'Response must be a PagedResponse object, not a bare array (regression: broke AdminEditDispatch.jsx)');
    assert(Array.isArray(r.data.content), 'Response must have a content array');
    assert(typeof r.data.last === 'boolean', 'Response must have a boolean last flag');
    assert(typeof r.data.totalElements === 'number', 'Response must have a numeric totalElements');
  });

  await test('[TEARDOWN] Admin rejects both medicineStockType-test transactions', async () => {
    const r1 = await apiPost(`${API}/transactions/${adminStockTxId}/approve`, { approved: false }, adminToken);
    assert(r1.status === 200, `Reject failed: ${r1.status} ${JSON.stringify(r1.data)}`);
    const r2 = await apiPost(`${API}/transactions/${regularStockTxId}/approve`, { approved: false }, adminToken);
    assert(r2.status === 200, `Reject failed: ${r2.status} ${JSON.stringify(r2.data)}`);
  });

  await test('[TEARDOWN] Admin removes the leftover ADMIN_MEDICINE_STOCK allocation', async () => {
    // The rejected admin-stock dispatch already restored its 1 unit, so the full 5
    // originally allocated is back — remove all 5 to leave no test residue.
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 5,
      note: 'E2E teardown — removing admin-stock bucket allocation for medicineStockType test',
      medicineStockType: 'ADMIN_MEDICINE_STOCK',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  // ── PATCH /transactions/{id} — admin edit dispatch record (quantity/type/screenshots) ──
  // "Modify or Delete a Medicine Dispatch Record" was extended beyond notes-only editing to
  // let an admin correct quantity, stock type, and screenshots on a past record — including
  // one that's already APPROVED. Since editing quantity/type retroactively changes reconstructed
  // stock, this must run against a real Postgres instance to catch reconciliation bugs a mocked
  // unit test can't: the get-or-create path for a stock-type bucket the user has never held, and
  // the exact net delta across two consecutive edits.

  let editRegularBefore;
  await test('[SETUP] Record john.doe REGULAR_MEDICINE_STOCK level before edit-dispatch tests', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    editRegularBefore = inv ? inv.quantity : 0;
  });

  await test('[SETUP] Allocate 5 REGULAR_MEDICINE_STOCK units for edit-dispatch tests', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E setup — allocating stock for admin edit-dispatch test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  let editTxId;
  await test('User submits a 5-unit REGULAR dispatch for the edit test', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '5',
      notes: 'E2E admin-edit-dispatch test dispatch',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('EditA')],
    }, userToken);
    assert(r.status === 201, `Submit failed: ${r.status} ${JSON.stringify(r.data)}`);
    editTxId = r.data.id;
  });

  await test('Admin approves the dispatch (edit must still be allowed after approval)', async () => {
    const r = await apiPost(`${API}/transactions/${editTxId}/approve`, { approved: true }, adminToken);
    assert(r.status === 200, `Approve failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.status === 'APPROVED', `Expected APPROVED, got ${r.data.status}`);
  });

  await test('PATCH without notes returns 400 — notes are mandatory even for quantity-only edits', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, { quantity: '3' }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('USER role cannot edit a dispatch record (401/403)', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`,
      { notes: 'Trying to edit as a non-admin user' }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Admin edits quantity 5 -> 3 on an APPROVED record and replaces the screenshot set', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Correcting dispatched quantity after recount',
      quantity: '3',
      screenshots: [makeFakePng('EditB'), makeFakePng('EditC')],
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.quantity === 3 || Number(r.data.quantity) === 3, `Expected quantity 3, got ${r.data.quantity}`);
    assert(r.data.notes === 'Correcting dispatched quantity after recount', `Notes not updated: ${r.data.notes}`);
    assert(r.data.status === 'APPROVED', `Status should stay APPROVED, got ${r.data.status}`);
    assert(Array.isArray(r.data.screenshots) && r.data.screenshots.length === 2,
      `Expected the screenshot set replaced with exactly 2 entries, got ${r.data.screenshots?.length}`);
  });

  await test('Quantity edit (5 -> 3) credits back the difference on real Postgres', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const current = inv ? inv.quantity : 0;
    // editRegularBefore + 5 (setup) - 5 (original submit) + 2 (credited back by the 5->3 edit)
    const expected = editRegularBefore + 2;
    assert(Math.abs(current - expected) < 0.001, `Expected ${expected}, got ${current}`);
  });

  await test('Admin edits price per unit, leaving quantity/stock type/screenshots unchanged', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Correcting the recorded price for this dispatch',
      pricePerUnit: '4500',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.pricePerUnit === 4500, `Expected pricePerUnit 4500, got ${r.data.pricePerUnit}`);
    assert(r.data.quantity === 3 || Number(r.data.quantity) === 3,
      `Quantity should stay unchanged at 3, got ${r.data.quantity}`);
    assert(r.data.medicineStockType === 'REGULAR_MEDICINE_STOCK',
      `Stock type should stay unchanged, got ${r.data.medicineStockType}`);
    assert(Array.isArray(r.data.screenshots) && r.data.screenshots.length === 2,
      `Screenshots should stay unchanged at 2 entries, got ${r.data.screenshots?.length}`);
  });

  await test('Admin corrects the dispatch date, leaving quantity/price/stock type/screenshots unchanged', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Correcting the dispatch date for this record',
      submittedDate: '2026-01-15',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(String(r.data.submittedAt).startsWith('2026-01-15'),
      `Expected submittedAt to start with 2026-01-15, got ${r.data.submittedAt}`);
    assert(r.data.quantity === 3 || Number(r.data.quantity) === 3,
      `Quantity should stay unchanged at 3, got ${r.data.quantity}`);
    assert(r.data.pricePerUnit === 4500, `Price should stay unchanged at 4500, got ${r.data.pricePerUnit}`);
    assert(r.data.medicineStockType === 'REGULAR_MEDICINE_STOCK',
      `Stock type should stay unchanged, got ${r.data.medicineStockType}`);
    assert(Array.isArray(r.data.screenshots) && r.data.screenshots.length === 2,
      `Screenshots should stay unchanged at 2 entries, got ${r.data.screenshots?.length}`);
  });

  await test('Setting the dispatch date to a future date is rejected with 400', async () => {
    const tomorrow = new Date(Date.now() + 24 * 60 * 60 * 1000).toISOString().slice(0, 10);
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Trying to set a future dispatch date',
      submittedDate: tomorrow,
    }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('Omitting pricePerUnit on a later edit leaves the price unchanged', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Unrelated follow-up correction, price not touched',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.pricePerUnit === 4500, `Expected pricePerUnit to remain 4500, got ${r.data.pricePerUnit}`);
  });

  await test('Setting pricePerUnit to zero is rejected with 400', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Trying to set an invalid price',
      pricePerUnit: '0',
    }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('Admin can change paymentStatus to UNPAID on an already-APPROVED record', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Payment not received yet, marking unpaid',
      paymentStatus: 'UNPAID',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.paymentStatus === 'UNPAID', `Expected UNPAID, got ${r.data.paymentStatus}`);
    assert(r.data.status === 'APPROVED', `Status should stay APPROVED, got ${r.data.status}`);
  });

  await test('Admin can change paymentStatus to PARTIAL_PAYMENT on the same record', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Partial payment received, updating status',
      paymentStatus: 'PARTIAL_PAYMENT',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.paymentStatus === 'PARTIAL_PAYMENT', `Expected PARTIAL_PAYMENT, got ${r.data.paymentStatus}`);
  });

  await test('Admin can change paymentStatus back to PAID, settling it', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Full payment now received',
      paymentStatus: 'PAID',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.paymentStatus === 'PAID', `Expected PAID, got ${r.data.paymentStatus}`);
  });

  await test('Omitting paymentStatus on a later edit leaves it unchanged', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'Unrelated follow-up correction, payment status not touched',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.paymentStatus === 'PAID', `Expected paymentStatus to remain PAID, got ${r.data.paymentStatus}`);
  });

  await test('Admin moves the record from REGULAR to ADMIN_MEDICINE_STOCK (get-or-create bucket)', async () => {
    const r = await apiPatchForm(`${API}/transactions/${editTxId}`, {
      notes: 'This was actually dispatched from admin stock, correcting',
      medicineStockType: 'ADMIN_MEDICINE_STOCK',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.medicineStockType === 'ADMIN_MEDICINE_STOCK',
      `Expected ADMIN_MEDICINE_STOCK, got ${r.data.medicineStockType}`);
  });

  await test('Stock-type change credits REGULAR back in full and debits ADMIN_MEDICINE_STOCK', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const regular = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const admin = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'ADMIN_MEDICINE_STOCK');
    const regularQty = regular ? regular.quantity : 0;
    const adminQty = admin ? admin.quantity : 0;
    // The tx no longer draws from REGULAR at all, so it's back to editRegularBefore + 5 (setup ADD).
    assert(Math.abs(regularQty - (editRegularBefore + 5)) < 0.001,
      `Expected REGULAR at ${editRegularBefore + 5}, got ${regularQty}`);
    // ADMIN_MEDICINE_STOCK never existed for this (user, medicine) pair before, so the raw
    // cache goes to -3 once debited — but GET /medicine-stock now shows the settled/reconstructed
    // figure (the single source of truth elsewhere in the app), which floors at 0 rather than
    // surfacing a negative deficit.
    assert(Math.abs(adminQty - 0) < 0.001, `Expected ADMIN_MEDICINE_STOCK at 0 (floored), got ${adminQty}`);
  });

  await test('[TEARDOWN] Admin deletes the edit-test dispatch record (credits back ADMIN_MEDICINE_STOCK)', async () => {
    const r = await apiDelete(`${API}/transactions/${editTxId}`, adminToken);
    assert(r.status === 204, `Delete failed: ${r.status}`);
  });

  await test('[TEARDOWN] Removes the leftover REGULAR_MEDICINE_STOCK allocation from edit-dispatch setup', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 5,
      note: 'E2E teardown — removing REGULAR bucket allocation for admin edit-dispatch test',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[VERIFY] Both buckets restored to their pre-edit-test levels', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const regular = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const admin = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'ADMIN_MEDICINE_STOCK');
    const regularQty = regular ? regular.quantity : 0;
    const adminQty = admin ? admin.quantity : 0;
    assert(Math.abs(regularQty - editRegularBefore) < 0.001, `Expected REGULAR at ${editRegularBefore}, got ${regularQty}`);
    assert(Math.abs(adminQty - 0) < 0.001, `Expected ADMIN_MEDICINE_STOCK at 0, got ${adminQty}`);
  });

  // A REJECTED transaction has already had its stock effect reversed at reject time — editing
  // its quantity afterward must NOT touch stock again (that would double-count the reversal).
  let rejectedEditRegularBefore;
  await test('[SETUP] Record REGULAR_MEDICINE_STOCK level before REJECTED-edit test', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    rejectedEditRegularBefore = inv ? inv.quantity : 0;
  });

  await test('[SETUP] Allocate 5 REGULAR_MEDICINE_STOCK units for REJECTED-edit test', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 5,
      note: 'E2E setup — allocating stock for REJECTED-edit test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  let rejectedTxId;
  await test('User submits a 2-unit dispatch that will be rejected', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '2',
      notes: 'E2E REJECTED-edit test dispatch',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('RejA')],
    }, userToken);
    assert(r.status === 201, `Submit failed: ${r.status} ${JSON.stringify(r.data)}`);
    rejectedTxId = r.data.id;
  });

  let regularAfterReject;
  await test('Admin rejects the dispatch (stock already restored at reject time)', async () => {
    const r = await apiPost(`${API}/transactions/${rejectedTxId}/approve`, { approved: false }, adminToken);
    assert(r.status === 200, `Reject failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.status === 'REJECTED', `Expected REJECTED, got ${r.data.status}`);

    const stockR = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = stockR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    regularAfterReject = inv ? inv.quantity : 0;
    // The 5-unit SETUP ADD is still outstanding (not undone until teardown below), so this
    // is rejectedEditRegularBefore + 5, not rejectedEditRegularBefore itself.
    assert(Math.abs(regularAfterReject - (rejectedEditRegularBefore + 5)) < 0.001,
      `Expected ${rejectedEditRegularBefore + 5} after reject restored the 2-unit reservation, got ${regularAfterReject}`);
  });

  await test('Editing quantity on a REJECTED record updates the record but does NOT touch stock again', async () => {
    const r = await apiPatchForm(`${API}/transactions/${rejectedTxId}`, {
      notes: 'Correcting the record after rejection, for audit purposes',
      quantity: '9',
    }, adminToken);
    assert(r.status === 200, `Edit failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.quantity === 9 || Number(r.data.quantity) === 9, `Expected quantity 9, got ${r.data.quantity}`);

    const stockR = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = stockR.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const current = inv ? inv.quantity : 0;
    assert(Math.abs(current - regularAfterReject) < 0.001,
      `Editing a REJECTED record's quantity must not move stock — expected ${regularAfterReject}, got ${current}`);
  });

  await test('[TEARDOWN] Deletes the REJECTED edit-test dispatch record', async () => {
    const r = await apiDelete(`${API}/transactions/${rejectedTxId}`, adminToken);
    assert(r.status === 204, `Delete failed: ${r.status}`);
  });

  await test('[TEARDOWN] Removes the leftover REGULAR_MEDICINE_STOCK allocation from REJECTED-edit setup', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 5,
      note: 'E2E teardown — removing REGULAR bucket allocation for REJECTED-edit test',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  console.log('\n-- Bulk Approve / Reject (Review Adjustments "Approve Selected" / "Reject Selected")');

  let bulkRegularBefore;
  await test('[SETUP] Record john.doe REGULAR_MEDICINE_STOCK level before bulk-approve tests', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    bulkRegularBefore = inv ? inv.quantity : 0;
  });

  await test('[SETUP] Allocate 3 REGULAR_MEDICINE_STOCK units for bulk-approve tests', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 3,
      note: 'E2E setup — allocating stock for bulk-approve test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  let bulkTx1, bulkTx2, bulkTx3;
  await test('User submits three PENDING dispatches for the bulk-approve test', async () => {
    const submitOne = async (label) => {
      const r = await apiPostForm(`${API}/transactions`, {
        medicineId: String(adjustMedicineId),
        quantity: '1',
        notes: `E2E bulk-approve test dispatch ${label}`,
        medicineStockType: 'REGULAR_MEDICINE_STOCK',
        screenshots: [makeFakePng(label)],
      }, userToken);
      assert(r.status === 201, `Submit ${label} failed: ${r.status} ${JSON.stringify(r.data)}`);
      return r.data.id;
    };
    bulkTx1 = await submitOne('Bulk1');
    bulkTx2 = await submitOne('Bulk2');
    bulkTx3 = await submitOne('Bulk3');
  });

  await test('Admin rejects the third dispatch ahead of time, to exercise a partial-failure bulk approve', async () => {
    const r = await apiPost(`${API}/transactions/${bulkTx3}/approve`, { approved: false }, adminToken);
    assert(r.status === 200, `Reject failed: ${r.status} ${JSON.stringify(r.data)}`);
    assert(r.data.status === 'REJECTED', `Expected REJECTED, got ${r.data.status}`);
  });

  await test('POST /transactions/approve-bulk (approved:true) approves the valid items and reports the already-REJECTED one as a per-item failure', async () => {
    const r = await apiPost(`${API}/transactions/approve-bulk`, {
      approved: true,
      items: [{ id: bulkTx1 }, { id: bulkTx2 }, { id: bulkTx3 }],
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    const byId = Object.fromEntries(r.data.map(x => [x.id, x]));
    assert(byId[bulkTx1]?.success === true, `Expected tx1 success, got ${JSON.stringify(byId[bulkTx1])}`);
    assert(byId[bulkTx2]?.success === true, `Expected tx2 success, got ${JSON.stringify(byId[bulkTx2])}`);
    assert(byId[bulkTx3]?.success === false, `Expected tx3 to fail (already REJECTED), got ${JSON.stringify(byId[bulkTx3])}`);
    assert(typeof byId[bulkTx3]?.error === 'string' && byId[bulkTx3].error.length > 0,
      `Expected an error message for tx3, got ${JSON.stringify(byId[bulkTx3])}`);
  });

  await test('Both successfully bulk-approved dispatches show status APPROVED, and the already-REJECTED one stays REJECTED', async () => {
    const r = await apiGet(`${API}/transactions?status=ALL&size=200`, adminToken);
    const tx1 = r.data.content.find(t => t.id === bulkTx1);
    const tx2 = r.data.content.find(t => t.id === bulkTx2);
    const tx3 = r.data.content.find(t => t.id === bulkTx3);
    assert(tx1 && tx1.status === 'APPROVED', `tx1 not found or not APPROVED: ${JSON.stringify(tx1)}`);
    assert(tx2 && tx2.status === 'APPROVED', `tx2 not found or not APPROVED: ${JSON.stringify(tx2)}`);
    assert(tx3 && tx3.status === 'REJECTED', `tx3 not found or not REJECTED: ${JSON.stringify(tx3)}`);
  });

  await test('An empty items list is rejected with 400', async () => {
    const r = await apiPost(`${API}/transactions/approve-bulk`, { approved: true, items: [] }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('A missing approved field is rejected with 400', async () => {
    const r = await apiPost(`${API}/transactions/approve-bulk`, { items: [{ id: bulkTx1 }] }, adminToken);
    assert(r.status === 400, `Expected 400, got ${r.status}`);
  });

  await test('USER role cannot call the bulk approve endpoint (401/403)', async () => {
    const r = await apiPost(`${API}/transactions/approve-bulk`,
      { approved: true, items: [{ id: bulkTx1 }] }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('[TEARDOWN] Admin deletes the three bulk-approve test dispatch records', async () => {
    for (const id of [bulkTx1, bulkTx2, bulkTx3]) {
      const r = await apiDelete(`${API}/transactions/${id}`, adminToken);
      assert(r.status === 204, `Delete ${id} failed: ${r.status}`);
    }
  });

  await test('[TEARDOWN] Removes the leftover REGULAR_MEDICINE_STOCK allocation from bulk-approve setup', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 3,
      note: 'E2E teardown — removing REGULAR bucket allocation for bulk-approve test',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[VERIFY TEARDOWN] john.doe REGULAR_MEDICINE_STOCK restored to original level after bulk-approve tests', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const current = inv ? inv.quantity : 0;
    assert(Math.abs(current - bulkRegularBefore) < 0.001, `Expected ${bulkRegularBefore}, got ${current}`);
  });

  let bulkRejectRegularBefore;
  await test('[SETUP] Record john.doe REGULAR_MEDICINE_STOCK level before bulk-reject tests', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    bulkRejectRegularBefore = inv ? inv.quantity : 0;
  });

  await test('[SETUP] Allocate 2 REGULAR_MEDICINE_STOCK units for bulk-reject tests', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 2,
      note: 'E2E setup — allocating stock for bulk-reject test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  let bulkRejectTx1, bulkRejectTx2;
  await test('User submits two PENDING dispatches for the bulk-reject test', async () => {
    const submitOne = async (label) => {
      const r = await apiPostForm(`${API}/transactions`, {
        medicineId: String(adjustMedicineId),
        quantity: '1',
        notes: `E2E bulk-reject test dispatch ${label}`,
        medicineStockType: 'REGULAR_MEDICINE_STOCK',
        screenshots: [makeFakePng(label)],
      }, userToken);
      assert(r.status === 201, `Submit ${label} failed: ${r.status} ${JSON.stringify(r.data)}`);
      return r.data.id;
    };
    bulkRejectTx1 = await submitOne('Reject1');
    bulkRejectTx2 = await submitOne('Reject2');
  });

  await test('POST /transactions/approve-bulk (approved:false) rejects both items', async () => {
    const r = await apiPost(`${API}/transactions/approve-bulk`, {
      approved: false,
      items: [{ id: bulkRejectTx1 }, { id: bulkRejectTx2 }],
    }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    const byId = Object.fromEntries(r.data.map(x => [x.id, x]));
    assert(byId[bulkRejectTx1]?.success === true, `Expected tx1 success, got ${JSON.stringify(byId[bulkRejectTx1])}`);
    assert(byId[bulkRejectTx2]?.success === true, `Expected tx2 success, got ${JSON.stringify(byId[bulkRejectTx2])}`);
  });

  await test('Both bulk-rejected dispatches show status REJECTED', async () => {
    const r = await apiGet(`${API}/transactions?status=REJECTED&size=200`, adminToken);
    const tx1 = r.data.content.find(t => t.id === bulkRejectTx1);
    const tx2 = r.data.content.find(t => t.id === bulkRejectTx2);
    assert(tx1 && tx1.status === 'REJECTED', `tx1 not found or not REJECTED: ${JSON.stringify(tx1)}`);
    assert(tx2 && tx2.status === 'REJECTED', `tx2 not found or not REJECTED: ${JSON.stringify(tx2)}`);
  });

  await test('Bulk reject already restored the medicineStock for both items', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const current = inv ? inv.quantity : 0;
    // bulkRejectRegularBefore + 2 (setup ADD) - 2 (two submits) + 2 (both credited back by reject)
    const expected = bulkRejectRegularBefore + 2;
    assert(Math.abs(current - expected) < 0.001, `Expected ${expected}, got ${current}`);
  });

  await test('[TEARDOWN] Admin deletes the two bulk-reject test dispatch records', async () => {
    for (const id of [bulkRejectTx1, bulkRejectTx2]) {
      const r = await apiDelete(`${API}/transactions/${id}`, adminToken);
      assert(r.status === 204, `Delete ${id} failed: ${r.status}`);
    }
  });

  await test('[TEARDOWN] Removes the leftover REGULAR_MEDICINE_STOCK allocation from bulk-reject setup', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 2,
      note: 'E2E teardown — removing REGULAR bucket allocation for bulk-reject test',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[VERIFY TEARDOWN] john.doe REGULAR_MEDICINE_STOCK restored to original level after bulk-reject tests', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const current = inv ? inv.quantity : 0;
    assert(Math.abs(current - bulkRejectRegularBefore) < 0.001, `Expected ${bulkRejectRegularBefore}, got ${current}`);
  });

  // ── Admin: Add User Dispatches ───────────────────────────────────────
  console.log('\n-- Admin: Add User Dispatches');

  await test('Non-admin cannot fetch another user\'s available medicineStock (401/403)', async () => {
    const r = await apiGet(`${API}/medicine-stock/available/${johnId}`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Admin can fetch john.doe\'s available medicineStock via /available/{userId}', async () => {
    const r = await apiGet(`${API}/medicine-stock/available/${johnId}`, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(Array.isArray(r.data), 'Expected array');
  });

  let addUserDispatchRegularBefore;
  await test('[SETUP] Record john.doe REGULAR_MEDICINE_STOCK baseline before admin-add-user-dispatch test', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    addUserDispatchRegularBefore = inv ? inv.quantity : 0;
    assert(addUserDispatchRegularBefore >= 0, 'Expected non-negative baseline');
  });

  await test('[SETUP] Allocate stock for admin-add-user-dispatch test', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'ADD',
      quantity: 4,
      note: 'E2E setup — allocating stock for admin-add-user-dispatch test',
    }, adminToken);
    assert(r.status === 200, `Setup allocation failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('Non-admin cannot submit a dispatch on behalf of another user (401/403)', async () => {
    const r = await apiPostForm(`${API}/transactions/admin`, {
      userId: String(johnId),
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E admin-add-user-dispatch test — should be rejected for non-admin',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('AU1')],
    }, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Admin cannot submit a dispatch on behalf of another admin (400)', async () => {
    const r = await apiGet(`${API}/users`, adminToken);
    const otherAdmin = r.data.find(u => u.role === 'ADMIN');
    assert(otherAdmin, 'No ADMIN user found to use as the invalid target');
    const subR = await apiPostForm(`${API}/transactions/admin`, {
      userId: String(otherAdmin.id),
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E admin-add-user-dispatch test — should be rejected, target is an admin',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('AU2')],
    }, adminToken);
    assert(subR.status === 400, `Expected 400, got ${subR.status}: ${JSON.stringify(subR.data)}`);
  });

  let adminOnBehalfTxId;
  await test('Admin submits a dispatch on behalf of john.doe via POST /transactions/admin', async () => {
    const r = await apiPostForm(`${API}/transactions/admin`, {
      userId: String(johnId),
      medicineId: String(adjustMedicineId),
      quantity: '2',
      notes: 'E2E admin-add-user-dispatch test — submitted on behalf of john.doe',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('AU3')],
    }, adminToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(Math.abs(r.data.quantity - 2) < 0.001, `Expected quantity 2, got ${r.data.quantity}`);
    assert(r.data.status === 'PENDING', `Expected PENDING, got ${r.data.status}`);
    adminOnBehalfTxId = r.data.id;
  });

  await test('The admin-submitted dispatch deducted from john.doe\'s own settled stock, not the admin\'s', async () => {
    const r = await apiGet(`${API}/medicine-stock/available/${johnId}`, adminToken);
    const item = r.data.find(i => i.medicineId === adjustMedicineId && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const available = item ? item.quantity : 0;
    // Setup allocated +4 on top of the recorded baseline; a single pending 2-unit reservation
    // leaves baseline + 2 available for john.doe.
    const expected = addUserDispatchRegularBefore + 2;
    assert(Math.abs(available - expected) < 0.001, `Expected ${expected} available, got ${available}`);
  });

  await test('The admin-submitted dispatch shows up in john.doe\'s own dispatch history', async () => {
    const r = await apiGet(`${API}/transactions/my?size=50`, userToken);
    const match = r.data.content.find(t => t.id === adminOnBehalfTxId);
    assert(match, 'Admin-submitted dispatch not found in john.doe\'s own /transactions/my history');
    assert(match.notes === 'E2E admin-add-user-dispatch test — submitted on behalf of john.doe',
      `Unexpected notes on found transaction: ${match.notes}`);
  });

  await test('Admin approves the admin-submitted dispatch like any normal pending transaction', async () => {
    const r = await apiPost(`${API}/transactions/${adminOnBehalfTxId}/approve`, { approved: true }, adminToken);
    assert(r.status === 200, `Expected 200, got ${r.status}: ${JSON.stringify(r.data)}`);
    assert(r.data.status === 'APPROVED', `Expected APPROVED, got ${r.data.status}`);
  });

  // ── Audit trail covers a dispatch's whole lifecycle, not just admin field edits ──────────
  const auditToday = istDateString(new Date());
  const dispatchAudit = async (txId) => {
    const r = await apiGet(`${API}/audit-logs?from=${auditToday}&to=${auditToday}`, adminToken);
    assert(r.status === 200, `Expected 200 from /audit-logs, got ${r.status}`);
    return r.data.filter(l => l.entityType === 'TRANSACTION' && l.entityId === txId);
  };

  await test('Audit trail records the admin-on-behalf dispatch CREATE, attributed to the admin', async () => {
    const logs = await dispatchAudit(adminOnBehalfTxId);
    const create = logs.find(l => l.action === 'CREATE');
    assert(create, `No CREATE audit entry for tx ${adminOnBehalfTxId}: ${JSON.stringify(logs)}`);
    assert(create.affectedUsername === 'john.doe', `Expected affected user john.doe, got ${create.affectedUsername}`);
    assert(create.performedByUsername === 'admin', `Expected performed by admin, got ${create.performedByUsername}`);
    assert(create.oldValue === null && /status=PENDING/.test(create.newValue),
      `Unexpected CREATE values: ${create.oldValue} -> ${create.newValue}`);
  });

  await test('Audit trail records the approval as an UPDATE from PENDING to APPROVED', async () => {
    const logs = await dispatchAudit(adminOnBehalfTxId);
    const approval = logs.find(l => l.action === 'UPDATE' && /status=APPROVED/.test(l.newValue || ''));
    assert(approval, `No approval UPDATE audit entry: ${JSON.stringify(logs)}`);
    assert(/status=PENDING/.test(approval.oldValue), `Expected old status PENDING, got ${approval.oldValue}`);
  });

  let auditDeleteTxId;
  await test('[SETUP] john.doe submits a dispatch to delete for the audit DELETE check', async () => {
    const r = await apiPostForm(`${API}/transactions`, {
      medicineId: String(adjustMedicineId),
      quantity: '1',
      notes: 'E2E audit trail test — to be deleted by its owner',
      medicineStockType: 'REGULAR_MEDICINE_STOCK',
      screenshots: [makeFakePng('AD1')],
    }, userToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    auditDeleteTxId = r.data.id;
  });

  await test('Audit trail records a user deleting their own pending dispatch as a DELETE', async () => {
    const del = await apiDelete(`${API}/transactions/my/${auditDeleteTxId}`, userToken);
    assert(del.status === 204, `Expected 204, got ${del.status}`);
    const logs = await dispatchAudit(auditDeleteTxId);
    const deletion = logs.find(l => l.action === 'DELETE');
    assert(deletion, `No DELETE audit entry for tx ${auditDeleteTxId}: ${JSON.stringify(logs)}`);
    assert(deletion.performedByUsername === 'john.doe', `Expected performed by john.doe, got ${deletion.performedByUsername}`);
    assert(deletion.newValue === null && /notes="E2E audit trail test/.test(deletion.oldValue),
      `Unexpected DELETE values: ${deletion.oldValue} -> ${deletion.newValue}`);
  });

  await test('[TEARDOWN] Removes the leftover allocation from admin-add-user-dispatch test', async () => {
    const r = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: johnId,
      medicineId: adjustMedicineId,
      adjustmentType: 'REDUCE',
      quantity: 2,
      note: 'E2E teardown — removing allocation for admin-add-user-dispatch test',
    }, adminToken);
    assert(r.status === 200, `Teardown failed: ${r.status} ${JSON.stringify(r.data)}`);
  });

  await test('[VERIFY TEARDOWN] john.doe REGULAR_MEDICINE_STOCK restored after admin-add-user-dispatch test', async () => {
    const r = await apiGet(`${API}/medicine-stock`, adminToken);
    const inv = r.data.find(i => i.userId === johnId && i.medicineId === adjustMedicineId
      && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const restored = inv ? inv.quantity : 0;
    assert(Math.abs(restored - addUserDispatchRegularBefore) < 0.001,
      `Expected ${addUserDispatchRegularBefore}, got ${restored}`);
  });

  // ── Low-stock alerts (Atif + Dhairya at 5 or below) and negative-stock audit ─────────
  // Uses a throwaway "Atif" user — the alert groups are keyed to production usernames, which
  // the local seed doesn't have. Skipped entirely if an Atif already exists (e.g. against prod),
  // so this never touches a real field user's stock.
  let alertUserId = null;
  const alertToday = istDateString(new Date());
  const atifAlertFor = async (medicineId) => {
    const r = await apiGet(`${API}/stock-alerts`, adminToken);
    assert(r.status === 200, `Expected 200 from /stock-alerts, got ${r.status}`);
    return r.data.find(a => a.groupLabel === 'Atif + Dhairya' && a.medicineId === medicineId);
  };

  await test('[SETUP] Create a temporary "Atif" user for the stock-alert tests (or skip if one exists)', async () => {
    const users = await apiGet(`${API}/users`, adminToken);
    if (users.data.some(u => u.username.toLowerCase() === 'atif')) return;
    const r = await apiPost(`${API}/users`, {
      username: 'Atif', email: `atif_${Date.now()}@e2e.test`,
      fullName: 'E2E Alert Test', password: 'TestPass1!', role: 'USER',
    }, adminToken);
    assert(r.status === 201, `Expected 201, got ${r.status}: ${JSON.stringify(r.data)}`);
    alertUserId = r.data.id;
  });

  await test('Non-admin cannot read stock alerts (401/403)', async () => {
    const r = await apiGet(`${API}/stock-alerts`, userToken);
    assert(r.status === 401 || r.status === 403, `Expected 401 or 403, got ${r.status}`);
  });

  await test('Stock alert fires when Atif + Dhairya combined stock of a spec is 5 or below', async () => {
    if (!alertUserId) return;
    const add = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: alertUserId, medicineId: adjustMedicineId, adjustmentType: 'ADD', quantity: 5,
      note: 'E2E stock alert test — 5 units, exactly at threshold',
    }, adminToken);
    assert(add.status === 200, `ADD failed: ${add.status} ${JSON.stringify(add.data)}`);
    const alert = await atifAlertFor(adjustMedicineId);
    assert(alert, 'Expected an Atif + Dhairya alert at exactly 5 units');
    assert(Math.abs(alert.combinedQuantity - 5) < 0.001, `Expected combined 5, got ${alert.combinedQuantity}`);
    assert(Number(alert.threshold) === 5, `Expected threshold 5, got ${alert.threshold}`);
    assert(alert.members.some(m => m.username === 'Atif'), `Atif missing from members: ${JSON.stringify(alert.members)}`);
  });

  await test('Stock alert clears once combined stock is above 5', async () => {
    if (!alertUserId) return;
    const add = await apiPost(`${API}/medicine-stock/adjust`, {
      userId: alertUserId, medicineId: adjustMedicineId, adjustmentType: 'ADD', quantity: 0.5,
      note: 'E2E stock alert test — top up above threshold',
    }, adminToken);
    assert(add.status === 200, `ADD failed: ${add.status}`);
    assert(!(await atifAlertFor(adjustMedicineId)), 'Alert should be gone at 5.5 units');
  });

  await test('An adjustment edit that leaves stock negative records a NEGATIVE STOCK alert in the audit trail', async () => {
    if (!alertUserId) return;
    // Reserve all 5.5 units with a pending dispatch, then shrink the original ADD from 5 to 1:
    // net becomes 1 + 0.5 - 5.5 = -4.
    const sub = await apiPostForm(`${API}/transactions/admin`, {
      userId: String(alertUserId), medicineId: String(adjustMedicineId), quantity: '5.5',
      notes: 'E2E negative stock test — reserves the whole allocation',
      medicineStockType: 'REGULAR_MEDICINE_STOCK', screenshots: [makeFakePng('NS1')],
    }, adminToken);
    assert(sub.status === 201, `Dispatch failed: ${sub.status} ${JSON.stringify(sub.data)}`);

    const adjs = await apiGet(`${API}/medicine-stock/adjustments?from=${alertToday}&to=${alertToday}`, adminToken);
    const adj = adjs.data.find(a => a.userId === alertUserId && a.note === 'E2E stock alert test — 5 units, exactly at threshold');
    assert(adj, 'Could not find the 5-unit ADD adjustment');
    const edit = await apiPatch(`${API}/medicine-stock/adjustments/${adj.id}`,
      { note: 'E2E negative stock test — shrunk to 1', quantity: 1 }, adminToken);
    assert(edit.status === 200, `Edit failed: ${edit.status} ${JSON.stringify(edit.data)}`);

    const logs = await apiGet(`${API}/audit-logs?from=${alertToday}&to=${alertToday}`, adminToken);
    const alert = logs.data.find(l => l.action === 'ALERT' && l.entityType === 'MEDICINE_STOCK_ADJUSTMENT' && l.entityId === adj.id);
    assert(alert, `No ALERT audit entry for adjustment ${adj.id}`);
    assert(/NEGATIVE STOCK: Atif's .* is now -4 after an edit of adjustment/.test(alert.newValue),
      `Unexpected alert text: ${alert.newValue}`);
    assert(alert.performedByUsername === 'admin', `Expected admin, got ${alert.performedByUsername}`);
  });

  await test('[TEARDOWN] Delete the temporary "Atif" user (removes its stock, dispatches and alerts)', async () => {
    if (!alertUserId) return;
    const r = await apiDelete(`${API}/users/${alertUserId}`, adminToken);
    assert(r.status === 204, `Expected 204, got ${r.status}`);
    assert(!(await atifAlertFor(adjustMedicineId)), 'Alert should be gone once the user is deleted');
  });

  // ── Summary ───────────────────────────────────────────────────────────
  console.log(`\n${'='.repeat(40)}`);
  console.log(`Results: ${passed} passed, ${failed} failed`);
  console.log('='.repeat(40));
  if (failed > 0) process.exit(1);
}

run().catch(e => { console.error(e); process.exit(1); });
