import React from 'react';
import {Link} from 'react-router-dom';
import {useAuth} from '../../context/AuthContext';
import StockAlertBell from '../../components/StockAlertBell';
export default function AdminDashboard(){
    const{user,logout}=useAuth();
    return(<div className="page"><div className="page-header"><h1>Admin Dashboard</h1><div className="page-header-actions"><StockAlertBell /><button onClick={logout} className="btn btn-secondary">Sign Out</button></div></div>
        <p>Welcome, {user?.fullName}</p>
        <div className="nav-cards">
            <Link to="/admin/add-user-dispatch" className="nav-card"><h2>➕ Add User Dispatches</h2><p>Submit a dispatch on behalf of a registered user</p></Link>
            <Link to="/admin/transactions" className="nav-card"><h2>✅ Review Adjustments</h2><p>Approve or reject pending requests</p></Link>
            <Link to="/admin/reports" className="nav-card"><h2>📊 View Reports</h2><p>MedicineStock, valuation and sales reports</p></Link>
            <Link to="/admin/dispatch-records" className="nav-card"><h2>✏️ Modify or Delete a Medicine Dispatch Record</h2><p>Search, edit notes or delete past dispatch records</p></Link>
            <Link to="/admin/modify-medicine-stock" className="nav-card"><h2>🔄 Modify Medicine Stock</h2><p>Add or reduce user medicine stock</p></Link>
            <Link to="/admin/medicine-stock-adjustments" className="nav-card"><h2>📝 Medicine Stock Modifications History</h2><p>Browse and delete medicine stock adjustment records</p></Link>
            <Link to="/admin/audit-trail" className="nav-card"><h2>🕵️ Audit Trail</h2><p>Who created, edited or deleted a stock adjustment or dispatch record, when, and any negative-stock alerts it caused</p></Link>
            <Link to="/admin/users" className="nav-card"><h2>👥 Manage Users</h2><p>Add users, manage access and passwords</p></Link>
            <Link to="/admin/medicines" className="nav-card"><h2>💊 Manage Medicines</h2><p>Add pharma companies and medicines</p></Link>
        </div>
    </div>);
}
