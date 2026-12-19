import React, { useEffect, useState } from 'react';
import * as api from '../api/api';

const specLabel = (type, spec) => {
    if (spec == null) return '';
    const n = Number(spec);
    return type === 'VIAL' ? `${n} ml` : `${n} mg (10 Tablets)`;
};

const fmtQty = (q) => {
    const n = Number(q);
    return Number.isInteger(n) ? String(n) : n.toFixed(1);
};

/**
 * Admin-panel low-stock notifier: a bell with a count bubble, plus a pop-up panel listing each
 * watched group's medicine specs at or below its threshold (rules live in StockAlertService).
 * The panel opens by itself once per page load when there are alerts, and can be closed and
 * reopened from the bell. A failed fetch hides the bell rather than blocking the dashboard.
 */
export default function StockAlertBell() {
    const [alerts, setAlerts] = useState(null);
    const [open, setOpen] = useState(false);

    useEffect(() => {
        let cancelled = false;
        api.getStockAlerts()
            .then(res => {
                if (cancelled) return;
                const data = Array.isArray(res.data) ? res.data : [];
                setAlerts(data);
                if (data.length > 0) setOpen(true);
            })
            .catch(() => { if (!cancelled) setAlerts(null); });
        return () => { cancelled = true; };
    }, []);

    if (alerts === null) return null;
    const count = alerts.length;

    return (
        <div className="stock-alert">
            <button
                type="button"
                className="stock-alert-bell"
                aria-label={count ? `${count} low stock alert${count === 1 ? '' : 's'}` : 'No low stock alerts'}
                aria-expanded={open}
                onClick={() => setOpen(o => !o)}>
                <span aria-hidden="true">🔔</span>
                {count > 0 && <span className="stock-alert-badge" data-testid="stock-alert-count">{count}</span>}
            </button>

            {open && (
                <div className="stock-alert-popup" role="dialog" aria-label="Low stock alerts">
                    <div className="stock-alert-popup-header">
                        <strong>Low stock alerts</strong>
                        <button type="button" className="stock-alert-close" aria-label="Close alerts"
                                onClick={() => setOpen(false)}>×</button>
                    </div>
                    {count === 0 ? (
                        <p className="stock-alert-empty">All watched stock is above its threshold.</p>
                    ) : (
                        <ul className="stock-alert-list">
                            {alerts.map(a => (
                                <li key={`${a.groupLabel}-${a.medicineId}`} className="stock-alert-item">
                                    <div className="stock-alert-title">
                                        {a.groupLabel}: {a.medicineName} {specLabel(a.medicineType, a.specification)}
                                    </div>
                                    <div className="stock-alert-detail">
                                        {fmtQty(a.combinedQuantity)} left combined (alert at {fmtQty(a.threshold)} or below)
                                        {a.members?.length > 0 && (
                                            <> · {a.members.map(m => `${m.username} ${fmtQty(m.quantity)}`).join(', ')}</>
                                        )}
                                    </div>
                                </li>
                            ))}
                        </ul>
                    )}
                </div>
            )}
        </div>
    );
}
