import React from 'react';
import { Building2, Calendar, MapPin, GraduationCap, ExternalLink, Bookmark, FileText, CheckCircle2, Sparkles, Send } from 'lucide-react';

export default function OpportunityCard({ opportunity, onSelect, isBookmarked, onToggleBookmark }) {
  const getCategoryClass = (cat) => {
    switch (cat) {
      case 'RECRUITMENT': return 'tag-recruitment';
      case 'SCHOLARSHIP': return 'tag-scholarship';
      case 'FELLOWSHIP': return 'tag-fellowship';
      case 'INTERNSHIP': return 'tag-internship';
      case 'COMPETITIVE_EXAM': return 'tag-exam';
      default: return 'tag-recruitment';
    }
  };

  const getCategoryLabel = (cat) => {
    switch (cat) {
      case 'RECRUITMENT': return 'Job / Recruitment';
      case 'SCHOLARSHIP': return 'Scholarship';
      case 'FELLOWSHIP': return 'Fellowship';
      case 'INTERNSHIP': return 'Internship';
      case 'COMPETITIVE_EXAM': return 'Competitive Exam';
      default: return cat;
    }
  };

  const daysLeft = opportunity.daysRemaining ?? 0;
  const isClosingSoon = opportunity.status === 'CLOSING_SOON' || (daysLeft <= 7 && daysLeft >= 0);

  const isLiveScraped = opportunity.isLiveScraped || opportunity.uniqueSourceId?.includes('LIVE');

  return (
    <div className={`opp-card ${isLiveScraped ? 'live-scraped-card' : ''} ${opportunity.newlySynced ? 'newly-synced-card' : ''}`}>
      <div>
        {/* Prominent Live Extraction Banner if Scraped from Official Govt Server */}
        {isLiveScraped && (
          <div className="live-scraped-banner-strip">
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.4rem' }}>
              <span className="live-radar-dot"></span>
              <span style={{ fontSize: '0.74rem', fontWeight: 800, color: '#166534' }}>
                🌐 Live Scraped from {opportunity.sourceAgency} Server
              </span>
            </div>
            <span style={{ fontSize: '0.68rem', color: '#15803d', background: '#dcfce7', padding: '0.1rem 0.4rem', borderRadius: '4px', fontWeight: 700 }}>
              {opportunity.dataVerificationMode === 'LIVE_PDF_VERIFIED' ? 'PDFBox Verified' : 'Live Ingestion'}
            </span>
          </div>
        )}

        <div className="opp-card-header">
          <div style={{ display: 'flex', alignItems: 'center', gap: '0.4rem', flexWrap: 'wrap' }}>
            <span className={`category-tag ${getCategoryClass(opportunity.category)}`}>
              {getCategoryLabel(opportunity.category)}
            </span>
            {opportunity.newlySynced && (
              <span className="newly-synced-pill" title="Freshly extracted in latest aggregation sync">
                <Sparkles size={11} />
                <span>Newly Synced</span>
              </span>
            )}
          </div>

          {opportunity.deadlineUndisclosed ? (
            <span className="deadline-indicator deadline-active" style={{ background: '#ecfdf5', color: '#047857', border: '1px solid #a7f3d0' }}>
              <Calendar size={13} />
              <strong>Window Open</strong>
              <span style={{ opacity: 0.9 }}>(Closing Date TBA)</span>
            </span>
          ) : (
            <span className={`deadline-indicator ${daysLeft < 0 ? 'deadline-archived' : isClosingSoon ? 'deadline-closing' : 'deadline-active'}`}>
              <Calendar size={13} />
              <strong>{opportunity.deadline}</strong>
              <span style={{ opacity: 0.85 }}>
                {daysLeft > 0 ? `(${daysLeft}d left)` : daysLeft === 0 ? '(Last day today)' : '(Closed / Archive)'}
              </span>
            </span>
          )}
        </div>

        <div className="opp-org">
          <Building2 size={14} />
          <span>{opportunity.organization}</span>
        </div>

        <h2 className="opp-title" onClick={() => onSelect(opportunity)} style={{ cursor: 'pointer' }}>
          {opportunity.title}
        </h2>

        {/* Gazette / Advertisement Reference Badge */}
        {opportunity.notificationReference && (
          <div className="notice-ref-badge">
            <FileText size={13} color="#2563eb" />
            <span>Official Gazette Ref: <strong>{opportunity.notificationReference}</strong></span>
          </div>
        )}

        {/* Extracted Deadline Clause Quote Box */}
        {opportunity.extractedDateSnippet && (
          <div className="extracted-clause-box">
            <span className="extracted-clause-label">Extracted Deadline Clause:</span>
            <p className="extracted-clause-text">"{opportunity.extractedDateSnippet}"</p>
          </div>
        )}

        <div className="opp-metadata-chips">
          <span className="meta-chip">
            <GraduationCap size={13} />
            {opportunity.qualification}
          </span>
          <span className="meta-chip">
            <MapPin size={13} />
            {opportunity.location}
          </span>
          {opportunity.maxAge && (
            <span className="meta-chip">
              Age: {opportunity.minAge ? `${opportunity.minAge}–` : '≤ '}{opportunity.maxAge} yrs
            </span>
          )}
          {opportunity.minPercentage != null && (
            <span className="meta-chip">
              Min: {opportunity.minPercentage}%{opportunity.relaxedMinPercentage != null ? ` (${opportunity.relaxedMinPercentage}% SC/PwD)` : ''}
            </span>
          )}
          {opportunity.eligibleCategories && (
            <span className="meta-chip" title="Category Reservation & Relaxation Norms">
              Cat: {opportunity.eligibleCategories.length > 42 ? opportunity.eligibleCategories.slice(0, 40) + '…' : opportunity.eligibleCategories}
            </span>
          )}
          {opportunity.applicationFee && (
            <span className="meta-chip">
              Fee: {opportunity.applicationFee.split('|')[0]}
            </span>
          )}
        </div>

        {/* Direct Portal Indicator */}
        <div className="portal-indicator-strip">
          <span style={{ fontSize: '0.75rem', color: '#64748b' }}>
            {daysLeft < 0 ? 'Gazette Source Portal:' : 'Direct Apply Portal:'}
          </span>
          <strong style={{ fontSize: '0.78rem', color: '#1e3a8a' }}>
            {opportunity.portalName || (opportunity.sourceAgency + ' Portal')}
          </strong>
        </div>
      </div>

      <div className="opp-footer">
        <button
          className="opp-primary-btn"
          onClick={() => onSelect(opportunity)}
        >
          Check Eligibility & Details
        </button>

        <div style={{ display: 'flex', gap: '0.4rem', alignItems: 'center' }}>
          {/* Direct Apply / Official Portal Button */}
          {daysLeft < 0 ? (
            <a
              href={opportunity.directApplyUrl || opportunity.officialUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="opp-apply-btn opp-gazette-portal-btn"
              title={`View official portal: ${opportunity.portalName || opportunity.directApplyUrl}`}
            >
              <ExternalLink size={13} />
              <span>Official Portal</span>
            </a>
          ) : (
            <a
              href={opportunity.directApplyUrl || opportunity.officialUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="opp-apply-btn"
              title={`Apply directly on official portal: ${opportunity.portalName || opportunity.directApplyUrl}`}
            >
              <Send size={13} />
              <span>Direct Apply</span>
            </a>
          )}

          {/* Official PDF / Circular Link */}
          {opportunity.notificationPdfUrl && (
            <a
              href={opportunity.notificationPdfUrl}
              target="_blank"
              rel="noopener noreferrer"
              className="opp-icon-btn pdf-btn"
              title="Open Official Gazette Notification (PDF)"
            >
              <FileText size={16} />
            </a>
          )}

          <button
            className={`opp-icon-btn ${isBookmarked ? 'active' : ''}`}
            onClick={() => onToggleBookmark(opportunity)}
            title={isBookmarked ? 'Bookmarked in Tracker' : 'Bookmark for Tracking'}
          >
            <Bookmark size={16} fill={isBookmarked ? 'currentColor' : 'none'} />
          </button>
        </div>
      </div>
    </div>
  );
}
