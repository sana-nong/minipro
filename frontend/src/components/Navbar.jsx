import React from 'react';
import { Landmark, RefreshCw, BookmarkCheck, Search, Database, UserCheck, Bell } from 'lucide-react';

export default function Navbar({
  activeTab,
  setActiveTab,
  onTriggerSync,
  isSyncing,
  unreadAlertsCount = 0,
  onToggleNotifications
}) {
  return (
    <header className="navbar">
      <div className="nav-inner">
        <div className="brand-section">
          <div className="brand-badge">
            <Landmark size={24} />
          </div>
          <div className="brand-info">
            <div className="brand-title-wrap">
              <h1>Centralized Government Opportunity Portal</h1>
              <span className="official-gov-badge">gov.in aggregator</span>
            </div>
            <p>Unified Citizen &amp; Student Portal for Recruitment, Scholarships, Fellowships &amp; Internships</p>
          </div>
        </div>

        <nav className="nav-actions">
          <button
            className={`tab-btn ${activeTab === 'browse' ? 'active' : ''}`}
            onClick={() => setActiveTab('browse')}
          >
            <Search size={16} />
            <span>Browse Opportunities</span>
          </button>

          <button
            className={`tab-btn ${activeTab === 'aggregation' ? 'active' : ''}`}
            onClick={() => setActiveTab('aggregation')}
          >
            <Database size={16} />
            <span>Aggregation Engine</span>
          </button>

          <button
            className={`tab-btn ${activeTab === 'tracker' ? 'active' : ''}`}
            onClick={() => setActiveTab('tracker')}
          >
            <BookmarkCheck size={16} />
            <span>Application Pipeline</span>
          </button>

          <button
            className={`tab-btn ${activeTab === 'matcher' ? 'active' : ''}`}
            onClick={() => setActiveTab('matcher')}
          >
            <UserCheck size={16} />
            <span>Profile Recommendations</span>
          </button>

          <button
            className="tab-btn"
            onClick={onToggleNotifications}
            style={{ position: 'relative', paddingRight: unreadAlertsCount > 0 ? '1.1rem' : undefined }}
            title="View Deadline Reminders & Live Sync Notifications (Objective 4)"
          >
            <Bell size={16} />
            <span>Alerts</span>
            {unreadAlertsCount > 0 && (
              <span style={{
                position: 'absolute',
                top: '2px',
                right: '4px',
                background: '#dc2626',
                color: 'white',
                borderRadius: '999px',
                fontSize: '0.65rem',
                fontWeight: 800,
                padding: '0.05rem 0.35rem',
                lineHeight: 1.2
              }}>
                {unreadAlertsCount}
              </span>
            )}
          </button>

          <button
            className="sync-quick-btn"
            onClick={onTriggerSync}
            disabled={isSyncing}
            title="Trigger automated crawler & PDF extraction across all government sources"
          >
            <RefreshCw size={15} className={isSyncing ? 'spin' : ''} />
            <span>{isSyncing ? 'Crawling...' : 'Sync Sources'}</span>
          </button>
        </nav>
      </div>
    </header>
  );
}
