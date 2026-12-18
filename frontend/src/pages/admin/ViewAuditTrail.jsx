import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import * as api from '../../api/api';
import MultiSelectDropdown from '../../components/MultiSelectDropdown';
import { downloadRowsAsCsv } from '../../exportUtils';
import { localDateStr } from '../../dateUtils';

const todayStr = () => localDateStr();
const weekAgoStr = () => {
    const d = new Date();
    d.setDate(d.getDate() - 7);
    return localDateStr(d);
};

// Same label shape as AdminEditDispatch — several medicines share a name and differ only by
// spec, so the name alone can't tell which one a row is about.
const specLabel = (type, spec) => {
    if (spec == null || spec === '') return '';
    const n = Number(spec);
    const s = Number.isFinite(n) ? String(n) : spec;
    return type === 'VIAL' ? `${s} ml` : `${s} mg (10 Tablets)`;
};

const entityTypeLabel = (type) =>
    type === 'TRANSACTION' ? 'Dispatch' : 'Stock Adjustment';

export default function ViewAuditTrail() {
    const [from, setFrom]     = useState(weekAgoStr());
    const [to, setTo]         = useState(todayStr());
    const [logs, setLogs]     = useState([]);
    const [searched, setSearched] = useState(false);
    const [loading, setLoading]   = useState(false);
    const [error, setError]       = useState('');

    // Client-side filters applied over fetched results, same "empty = no filter" convention as
    // ViewMedicineStockAdjustments.
    const [entityTypeFilter, setEntityTypeFilter] = useState([]);
    const [actionFilter, setActionFilter]         = useState([]);
    const [userFilter, setUserFilter]             = useState([]);

    const isValid = Boolean(from) && Boolean(to) && from <= to;

    const handleSearch = async () => {
        if (!isValid) return;
        setLoading(true);
        setError('');
        try {
            const res = await api.getAuditLogs(from, to);
            setLogs(res.data);
            setSearched(true);
            setEntityTypeFilter([]);
            setActionFilter([]);
            setUserFilter([]);
        } catch {
            setError('Failed to load audit trail. Please try again.');
        } finally {
            setLoading(false);
        }
    };

    const uniqueUsers = [...new Set(logs.map(l => l.affectedUsername))].sort();

    const displayed = logs
        .filter(l => entityTypeFilter.length === 0 || entityTypeFilter.includes(l.entityType))
        .filter(l => actionFilter.length === 0 || actionFilter.includes(l.action))
        .filter(l => userFilter.length === 0 || userFilter.includes(l.affectedUsername));

    const handleExportExcel = () => {
        if (!displayed.length) return;
        const headers = ['Date', 'Entity', 'Action', 'User', 'Medicine', 'Old Value', 'New Value', 'Performed By'];
        const rows = displayed.map(l => [
            l.performedAt || '',
            entityTypeLabel(l.entityType),
            l.action || '',
            l.affectedUsername || '',
            [l.medicineName, specLabel(l.medicineType, l.specification)].filter(Boolean).join(' '),
            l.oldValue || '',
            l.newValue || '',
            l.performedByUsername || '',
        ]);
        downloadRowsAsCsv(headers, rows, 'audit-trail');
    };

    return (
        <div className="page">
            <div className="page-header">
                <h1>Audit Trail</h1>
                <Link to="/admin/dashboard" className="btn btn-secondary">← Back</Link>
            </div>

            <div role="note" className="alert" style={{ background: '#fff8e1', borderColor: '#f9a825', marginBottom: '1rem' }}>
                Every create, edit and delete made to a medicine stock adjustment or dispatch record, with who made it and the before/after values. ALERT rows flag a change that left a user's stock negative.
            </div>

            {error && <div role="alert" className="alert alert-error">{error}</div>}

            <div className="form-card">
                <div className="form-row">
                    <div className="form-group">
                        <label htmlFor="from-date">From Date</label>
                        <input
                            id="from-date"
                            type="date"
                            value={from}
                            onChange={e => { setFrom(e.target.value); setSearched(false); }}
                        />
                    </div>
                    <div className="form-group">
                        <label htmlFor="to-date">To Date</label>
                        <input
                            id="to-date"
                            type="date"
                            value={to}
                            onChange={e => { setTo(e.target.value); setSearched(false); }}
                        />
                    </div>
                </div>

                {from > to && (
                    <p className="form-error" role="alert">
                        "From" date must be before or equal to "To" date.
                    </p>
                )}

                <button
                    type="button"
                    className="btn btn-primary"
                    disabled={!isValid || loading}
                    onClick={handleSearch}>
                    {loading ? 'Searching…' : 'Search'}
                </button>
            </div>

            {searched && (
                <>
                    {logs.length === 0 ? (
                        <p className="empty-state">No audit log entries found for the selected date range.</p>
                    ) : (
                        <div className="form-section" style={{ marginTop: '1.5rem' }}>
                            <div className="form-row" style={{ marginBottom: '1rem' }}>
                                <MultiSelectDropdown
                                    id="entity-type-filter"
                                    label="Record Type"
                                    allLabel="All Types"
                                    options={[
                                        { value: 'MEDICINE_STOCK_ADJUSTMENT', label: 'Stock Adjustment' },
                                        { value: 'TRANSACTION', label: 'Dispatch' },
                                    ]}
                                    selected={entityTypeFilter}
                                    onChange={setEntityTypeFilter}
                                />
                                <MultiSelectDropdown
                                    id="action-filter"
                                    label="Action"
                                    allLabel="All Actions"
                                    options={[
                                        { value: 'CREATE', label: 'Create' },
                                        { value: 'UPDATE', label: 'Update' },
                                        { value: 'DELETE', label: 'Delete' },
                                        { value: 'ALERT', label: 'Negative Stock Alert' },
                                    ]}
                                    selected={actionFilter}
                                    onChange={setActionFilter}
                                />
                                <MultiSelectDropdown
                                    id="user-filter"
                                    label="User"
                                    allLabel="All Users"
                                    options={uniqueUsers.map(u => ({ value: u, label: u }))}
                                    selected={userFilter}
                                    onChange={setUserFilter}
                                />
                            </div>

                            <div className="page-header" style={{ marginBottom: '0.5rem' }}>
                                <h2>Results ({displayed.length})</h2>
                                <button type="button" className="btn btn-secondary btn-sm" onClick={handleExportExcel}>
                                    Download Excel
                                </button>
                            </div>
                            <div className="table-wrapper">
                                <table className="data-table">
                                    <thead>
                                        <tr>
                                            <th>Date</th>
                                            <th>Record Type</th>
                                            <th>Action</th>
                                            <th>User</th>
                                            <th>Medicine</th>
                                            <th>Old Value</th>
                                            <th>New Value</th>
                                            <th>Performed By</th>
                                        </tr>
                                    </thead>
                                    <tbody>
                                        {displayed.map(l => (
                                            <tr key={l.id}>
                                                <td>{l.performedAt || '—'}</td>
                                                <td>{entityTypeLabel(l.entityType)}</td>
                                                <td>
                                                    <span className={`status-badge ${
                                                        l.action === 'CREATE' ? 'badge-approved'
                                                            : (l.action === 'DELETE' || l.action === 'ALERT') ? 'badge-rejected' : 'badge-pending'
                                                    }`}>
                                                        {l.action}
                                                    </span>
                                                </td>
                                                <td>{l.affectedUsername}</td>
                                                <td>
                                                    {l.medicineName}
                                                    {specLabel(l.medicineType, l.specification) && (
                                                        <><br /><small>{specLabel(l.medicineType, l.specification)}</small></>
                                                    )}
                                                </td>
                                                <td>{l.oldValue || '—'}</td>
                                                <td>{l.newValue || '—'}</td>
                                                <td>{l.performedByUsername || '—'}</td>
                                            </tr>
                                        ))}
                                    </tbody>
                                </table>
                            </div>
                        </div>
                    )}
                </>
            )}
        </div>
    );
}
