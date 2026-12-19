import React, { useState, useEffect } from 'react';
import { Link } from 'react-router-dom';
import * as api from '../../api/api';
import { localDateStr } from '../../dateUtils';

const specLabel = (type, spec, concentration) =>
    type === 'VIAL' ? `${concentration ?? spec} mg/ml` : `${spec} mg (10 Tablets)`;

export default function ModifyMedicineStock() {
    const [users, setUsers]         = useState([]);
    const [medicines, setMedicines] = useState([]);
    const [medicineStock, setMedicineStock] = useState([]);
    const today = localDateStr();
    const [form, setForm]           = useState({
        userId: '', medicineId: '', adjustmentType: 'ADD',
        quantity: '', note: '', medicineStockType: 'REGULAR_MEDICINE_STOCK',
        internalMovement: false, inTransit: false, transitDays: 2,
        adjustmentDate: today,
    });
    const [msg, setMsg]             = useState('');
    const [err, setErr]             = useState('');
    const [submitting, setSubmitting] = useState(false);

    const reload = () =>
        api.getAdminMedicineStock().then(r => setMedicineStock(r.data));

    useEffect(() => {
        api.getUsers().then(r => setUsers(r.data));
        api.getMedicines().then(r => setMedicines(r.data));
        reload();
    }, []);

    const set = field => e => setForm(f => ({ ...f, [field]: e.target.value }));

    // Only non-admin users can hold medicineStock
    const eligibleUsers = users.filter(u => u.active && u.role !== 'ADMIN');

    const currentQty = (() => {
        if (!form.userId || !form.medicineId) return null;
        const found = medicineStock.find(
            i => String(i.userId) === form.userId &&
                 String(i.medicineId) === form.medicineId &&
                 i.medicineStockType === form.medicineStockType
        );
        return found?.quantity ?? 0;
    })();

    const isValid =
        form.userId && form.medicineId && form.adjustmentType &&
        Number(form.quantity) >= 0.1 &&
        form.note.trim().length >= 5 &&
        form.adjustmentDate && form.adjustmentDate <= today;

    const handle = async e => {
        e.preventDefault();
        setMsg(''); setErr(''); setSubmitting(true);
        try {
            await api.adjustMedicineStock({
                userId:          Number(form.userId),
                medicineId:      Number(form.medicineId),
                adjustmentType:  form.adjustmentType,
                quantity:        Number(form.quantity),
                note:            form.note.trim(),
                medicineStockType:   form.medicineStockType,
                internalMovement: form.internalMovement,
                inTransit:       form.inTransit,
                transitDays:     form.inTransit ? Number(form.transitDays) : 2,
                adjustmentDate:  form.adjustmentDate,
            });
            setMsg(`Medicine stock ${form.adjustmentType === 'ADD' ? 'added' : 'reduced'} successfully.`);
            setForm(f => ({ ...f, quantity: '', note: '' }));
            reload();
        } catch (ex) {
            const status = ex.response?.status;
            if (status === 409) {
                setErr(`Insufficient stock. Current quantity: ${Number(currentQty ?? 0).toFixed(1)}.`);
            } else {
                setErr(ex.response?.data?.message || 'Failed to modify medicine stock.');
            }
        } finally {
            setSubmitting(false);
        }
    };

    const selectedMedicine = medicines.find(m => String(m.id) === form.medicineId);

    // Group medicineStock by type for display
    const regularStock       = medicineStock.filter(i => i.quantity > 0 && i.medicineStockType === 'REGULAR_MEDICINE_STOCK');
    const adminMedicineStock = medicineStock.filter(i => i.quantity > 0 && i.medicineStockType === 'ADMIN_MEDICINE_STOCK');

    const MedicineStockTable = ({ items, caption }) => (
        items.length > 0 ? (
            <div className="form-section" style={{ marginTop: '2rem' }}>
                <h2>{caption}</h2>
                <div className="table-wrapper">
                    <table className="data-table">
                        <thead>
                            <tr>
                                <th>User</th>
                                <th>Medicine</th>
                                <th>Type</th>
                                <th>Specification</th>
                                <th>Price</th>
                                <th>Quantity</th>
                            </tr>
                        </thead>
                        <tbody>
                            {items.map(i => (
                                <tr key={i.id}>
                                    <td>{i.username}</td>
                                    <td>{i.medicineName}</td>
                                    <td>{i.medicineType}</td>
                                    <td>{i.medicineType === 'VIAL'
                                        ? `${i.concentrationMgPerMl ?? i.specification} mg/ml`
                                        : `${i.specification} ${i.specUnit}`}</td>
                                    <td>Rs {i.price?.toLocaleString('en-IN')}</td>
                                    <td><span className="qty-badge">{Number(i.quantity).toFixed(1)}</span></td>
                                </tr>
                            ))}
                        </tbody>
                    </table>
                </div>
            </div>
        ) : null
    );

    return (
        <div className="page">
            <div className="page-header">
                <h1>Modify Medicine Stock</h1>
                <Link to="/admin/dashboard" className="btn btn-secondary">← Back</Link>
            </div>
            <p className="page-subtitle">Add or reduce medicine stock for a user. A note explaining the reason is required.</p>

            {msg && <div role="alert" className="alert alert-success">{msg}</div>}
            {err && <div role="alert" className="alert alert-error">{err}</div>}

            <div className="form-card">
                <form onSubmit={handle}>
                    <div className="form-group">
                        <label htmlFor="user-select">User</label>
                        <select id="user-select" value={form.userId} onChange={set('userId')} required>
                            <option value="">-- Select User --</option>
                            {eligibleUsers.map(u => (
                                <option key={u.id} value={u.id}>
                                    {u.fullName} ({u.username})
                                </option>
                            ))}
                        </select>
                    </div>

                    <div className="form-group">
                        <label htmlFor="medicine-select">Medicine</label>
                        <select id="medicine-select" value={form.medicineId}
                            onChange={e => setForm(f => ({ ...f, medicineId: e.target.value, quantity: '' }))} required>
                            <option value="">-- Select Medicine --</option>
                            {medicines.map(m => (
                                <option key={m.id} value={m.id}>
                                    {m.name} – {specLabel(m.type, m.specification, m.concentrationMgPerMl)} — Rs {m.price?.toLocaleString('en-IN')}
                                </option>
                            ))}
                        </select>
                    </div>

                    <div className="form-group">
                        <label htmlFor="medicine-stock-type-select">Stock Type</label>
                        <select id="medicine-stock-type-select" value={form.medicineStockType}
                            onChange={set('medicineStockType')} required>
                            <option value="REGULAR_MEDICINE_STOCK">Regular Medicine Stock</option>
                            <option value="ADMIN_MEDICINE_STOCK">Admin Medicine Stock</option>
                        </select>
                    </div>

                    {form.userId && form.medicineId && (
                        <div className="availability-badge">
                            Current {form.medicineStockType === 'ADMIN_MEDICINE_STOCK' ? 'admin medicine stock' : 'quantity'} for user:{' '}
                            <strong>{Number(currentQty).toFixed(1)}</strong> units
                            {selectedMedicine && (
                                <span style={{ marginLeft: '1rem' }}>
                                    Price: <strong>Rs {selectedMedicine.price?.toLocaleString('en-IN')}</strong>
                                </span>
                            )}
                        </div>
                    )}

                    <div className="form-group">
                        <label htmlFor="type-select">Adjustment Type</label>
                        <select id="type-select" value={form.adjustmentType} onChange={set('adjustmentType')} required>
                            <option value="ADD">Add Medicine Stock</option>
                            <option value="REDUCE">Reduce Medicine Stock</option>
                        </select>
                    </div>

                    <div className="form-group">
                        <label htmlFor="qty-input">
                            Quantity
                            {form.adjustmentType === 'REDUCE' && currentQty !== null &&
                                ` (max ${currentQty})`}
                        </label>
                        <input id="qty-input" type="number" min="0.1" step="0.1"
                            max={form.adjustmentType === 'REDUCE' && currentQty !== null ? currentQty : undefined}
                            value={form.quantity}
                            disabled={!form.medicineId}
                            onChange={set('quantity')}
                            required />
                    </div>

                    <div className="form-group">
                        <label htmlFor="note-input">
                            Reason for Modification <span className="required">*</span>
                        </label>
                        <textarea id="note-input" rows={3}
                            placeholder="e.g. Sent to Suma"
                            value={form.note} onChange={set('note')}
                            maxLength={500} />
                        <small>{form.note.length}/500 characters (minimum 5)</small>
                    </div>

                    <div className="form-group">
                        <label htmlFor="adjustment-date-input">
                            Adjustment Date <span className="required">*</span>
                        </label>
                        <input
                            id="adjustment-date-input"
                            type="date"
                            value={form.adjustmentDate}
                            max={today}
                            onChange={set('adjustmentDate')}
                            required
                        />
                    </div>

                    <div className="checkbox-row">
                        <input
                            id="internal-movement-checkbox"
                            type="checkbox"
                            checked={form.internalMovement}
                            onChange={e => setForm(f => ({ ...f, internalMovement: e.target.checked }))}
                        />
                        <label htmlFor="internal-movement-checkbox">
                            Internal Movement
                        </label>
                    </div>

                    <div className="checkbox-row" style={{ alignItems: 'flex-start' }}>
                        <input
                            id="in-transit-checkbox"
                            type="checkbox"
                            checked={form.inTransit}
                            onChange={e => setForm(f => ({
                                ...f,
                                inTransit: e.target.checked,
                                transitDays: e.target.checked ? f.transitDays : 2,
                            }))}
                        />
                        <div>
                            <label htmlFor="in-transit-checkbox" style={{ cursor: 'pointer' }}>
                                In Transit
                            </label>
                            {form.inTransit && (
                                <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginTop: '0.4rem' }}>
                                    <label htmlFor="transit-days-input" style={{ fontWeight: 'normal', marginBottom: 0 }}>
                                        Days in transit:
                                    </label>
                                    <input
                                        id="transit-days-input"
                                        type="number"
                                        min="1"
                                        max="365"
                                        value={form.transitDays}
                                        onChange={e => setForm(f => ({ ...f, transitDays: e.target.value }))}
                                        style={{ width: '70px' }}
                                    />
                                </div>
                            )}
                            {!form.inTransit && (
                                <small style={{ display: 'block', fontWeight: 'normal', color: '#666' }}>
                                    Stock will appear separately in reports for the specified number of days, then merge into total.
                                </small>
                            )}
                        </div>
                    </div>

                    <button type="submit" className="btn btn-primary"
                        disabled={!isValid || submitting}>
                        {submitting ? 'Saving…' : `${form.adjustmentType === 'ADD' ? 'Add' : 'Reduce'} Medicine Stock`}
                    </button>
                </form>
            </div>

            <MedicineStockTable items={regularStock} caption="Current Regular Medicine Stock" />
            <MedicineStockTable items={adminMedicineStock} caption="Current Admin Medicine Stock" />
        </div>
    );
}
