import React, { useState } from 'react';
import { UserCheck, CheckCircle2, AlertTriangle, Bookmark, ExternalLink, Sparkles, Award, MapPin, Calendar } from 'lucide-react';
import { recommendOpportunities } from '../services/api';

const QUAL_OPTIONS = [
  'B.Tech / B.E (Engineering)',
  'M.Tech / M.E (Post Graduate Engineering)',
  'Diploma in Engineering',
  'B.Sc / BCA / Graduate (Any Degree)',
  'M.Sc / MCA / MBA',
  '10+2 / 12th Pass',
  '10th / SSLC / ITI',
  'CA / ICWA / Finance',
  'MBBS / MD (Medical)',
  'Ph.D (Doctorate)'
];

export default function ProfileMatcherModal({ onSelectOpportunity, isBookmarked, onToggleBookmark }) {
  const [profile, setProfile] = useState({
    qualification: 'B.Tech / B.E (Engineering)',
    skills: 'Electronics, Computer Science, Engineering, Trainee, Space',
    age: 23,
    percentage: 72,
    reservationCategory: 'General',
    preferredLocation: 'All India',
    preferredCategory: 'ALL',
    includeExpired: false
  });

  const [results, setResults] = useState(null);
  const [loading, setLoading] = useState(false);
  const [showOnlyEligible, setShowOnlyEligible] = useState(false);

  const handleMatchAll = async (e) => {
    e.preventDefault();
    setLoading(true);
    try {
      const data = await recommendOpportunities(profile);
      setResults(data);
    } catch (err) {
      console.error(err);
    } finally {
      setLoading(false);
    }
  };

  const displayedResults = results
    ? (showOnlyEligible ? results.filter(r => r.eligible) : results)
    : [];
  const eligibleCount = results ? results.filter(r => r.eligible).length : 0;
  const highRecCount = results ? results.filter(r => r.matchTier === 'HIGHLY_RECOMMENDED').length : 0;

  const getTierBadge = (tier, score) => {
    switch (tier) {
      case 'HIGHLY_RECOMMENDED':
        return { label: `Highly Recommended (${score}%)`, bg: '#dcfce7', color: '#166534', border: '#86efac' };
      case 'ELIGIBLE_MATCH':
        return { label: `Eligible Match (${score}%)`, bg: '#dbeafe', color: '#1e40af', border: '#93c5fd' };
      case 'PARTIAL_MATCH':
        return { label: `Partial Match (${score}%)`, bg: '#fef3c7', color: '#92400e', border: '#fcd34d' };
      default:
        return { label: `Not Eligible (${score}%)`, bg: '#fee2e2', color: '#991b1b', border: '#fca5a5' };
    }
  };

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1.5rem' }}>
      <div style={{
        background: 'white',
        border: '1px solid #cbd5e1',
        borderRadius: '12px',
        padding: '1.5rem',
        boxShadow: '0 1px 3px rgba(0,0,0,0.05)'
      }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'flex-start', flexWrap: 'wrap', gap: '0.75rem' }}>
          <div>
            <h2 style={{ fontSize: '1.25rem', fontWeight: 800, color: '#0f172a', display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
              <UserCheck size={22} color="#1e3a8a" />
              Intelligent Candidate Profile Matcher &amp; Recommendation Engine (Objective 3)
            </h2>
            <p style={{ fontSize: '0.85rem', color: '#64748b', marginTop: '0.2rem', marginBottom: '1.25rem' }}>
              Computes ranked opportunity recommendations with statutory reservation age relaxations (OBC +3 yrs, SC/ST +5 yrs, PwD +10 yrs), degree compatibility, and domain skill overlap.
            </p>
          </div>
          <span className="demo-pill" style={{ background: '#eff6ff', color: '#1d4ed8', fontWeight: 700 }}>
            <Sparkles size={13} /> Weighted Scoring Engine (0–100%)
          </span>
        </div>

        <form onSubmit={handleMatchAll} style={{
          display: 'grid',
          gridTemplateColumns: 'repeat(auto-fit, minmax(210px, 1fr))',
          gap: '1rem',
          background: '#f8fafc',
          padding: '1.25rem',
          borderRadius: '10px',
          border: '1px solid #e2e8f0'
        }}>
          <div>
            <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Highest Qualification / Degree</label>
            <select
              className="filter-select"
              style={{ width: '100%', marginTop: '0.3rem' }}
              value={profile.qualification}
              onChange={(e) => setProfile(p => ({ ...p, qualification: e.target.value }))}
            >
              {QUAL_OPTIONS.map(q => <option key={q} value={q}>{q}</option>)}
            </select>
          </div>

          <div>
            <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Branch / Skills / Interest Keywords</label>
            <input
              type="text"
              className="filter-select"
              style={{ width: '100%', marginTop: '0.3rem' }}
              placeholder="e.g. CSE, Electronics, Space, Security"
              value={profile.skills}
              onChange={(e) => setProfile(p => ({ ...p, skills: e.target.value }))}
            />
          </div>

          <div>
            <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Candidate Age (Years)</label>
            <input
              type="number"
              className="filter-select"
              style={{ width: '100%', marginTop: '0.3rem' }}
              value={profile.age}
              onChange={(e) => setProfile(p => ({ ...p, age: Number(e.target.value) }))}
            />
          </div>

          <div>
            <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Reservation Category</label>
            <select
              className="filter-select"
              style={{ width: '100%', marginTop: '0.3rem' }}
              value={profile.reservationCategory}
              onChange={(e) => setProfile(p => ({ ...p, reservationCategory: e.target.value }))}
            >
              <option value="General">General / UR (0 yrs)</option>
              <option value="EWS">EWS (0 yrs)</option>
              <option value="OBC">OBC (+3 yrs relaxation)</option>
              <option value="SC">SC (+5 yrs relaxation)</option>
              <option value="ST">ST (+5 yrs relaxation)</option>
              <option value="PwD">PwD (+10 yrs relaxation)</option>
            </select>
          </div>

          <div>
            <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Academic Score (%)</label>
            <input
              type="number"
              className="filter-select"
              style={{ width: '100%', marginTop: '0.3rem' }}
              value={profile.percentage}
              onChange={(e) => setProfile(p => ({ ...p, percentage: Number(e.target.value) }))}
            />
          </div>

          <div>
            <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Preferred Opportunity Type</label>
            <select
              className="filter-select"
              style={{ width: '100%', marginTop: '0.3rem' }}
              value={profile.preferredCategory}
              onChange={(e) => setProfile(p => ({ ...p, preferredCategory: e.target.value }))}
            >
              <option value="ALL">All Categories</option>
              <option value="RECRUITMENT">Jobs &amp; Recruitments</option>
              <option value="COMPETITIVE_EXAM">Competitive Exams</option>
              <option value="FELLOWSHIP">Fellowships &amp; Research</option>
              <option value="SCHOLARSHIP">Scholarships</option>
              <option value="INTERNSHIP">Internships &amp; Apprenticeships</option>
            </select>
          </div>

          <div>
            <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Preferred Location</label>
            <input
              type="text"
              className="filter-select"
              style={{ width: '100%', marginTop: '0.3rem' }}
              placeholder="All India, Bengaluru, Panchkula..."
              value={profile.preferredLocation}
              onChange={(e) => setProfile(p => ({ ...p, preferredLocation: e.target.value }))}
            />
          </div>

          <div style={{ display: 'flex', alignItems: 'flex-end' }}>
            <button
              type="submit"
              className="sync-quick-btn"
              style={{ width: '100%', justifyContent: 'center', height: '42px' }}
              disabled={loading}
            >
              {loading ? 'Ranking Recommendations...' : 'Generate Personalized Matches'}
            </button>
          </div>
        </form>
      </div>

      {results && (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
          <div style={{
            display: 'flex',
            justifyContent: 'space-between',
            alignItems: 'center',
            flexWrap: 'wrap',
            gap: '0.75rem',
            background: '#f8fafc',
            padding: '0.85rem 1.25rem',
            borderRadius: '10px',
            border: '1px solid #e2e8f0'
          }}>
            <div style={{ display: 'flex', alignItems: 'center', gap: '1rem', flexWrap: 'wrap' }}>
              <h3 style={{ fontSize: '1.05rem', fontWeight: 800, color: '#0f172a' }}>
                Ranked Recommendations: {eligibleCount} Eligible of {results.length} Active Notices
              </h3>
              {highRecCount > 0 && (
                <span className="demo-pill" style={{ background: '#dcfce7', color: '#166534', fontWeight: 700 }}>
                  <Award size={13} /> {highRecCount} Top Matches (&ge;80%)
                </span>
              )}
            </div>

            <label style={{ display: 'flex', alignItems: 'center', gap: '0.4rem', fontSize: '0.82rem', fontWeight: 600, color: '#334155', cursor: 'pointer' }}>
              <input
                type="checkbox"
                checked={showOnlyEligible}
                onChange={(e) => setShowOnlyEligible(e.target.checked)}
              />
              Show Eligible Matches Only
            </label>
          </div>

          <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fill, minmax(380px, 1fr))', gap: '1rem' }}>
            {displayedResults.map((item) => {
              const opp = item.opportunity;
              const badge = getTierBadge(item.matchTier, item.matchScore);
              const bookmarked = isBookmarked ? isBookmarked(opp.id) : false;

              return (
                <div
                  key={opp.id}
                  style={{
                    background: 'white',
                    borderRadius: '12px',
                    border: `1px solid ${badge.border}`,
                    padding: '1.25rem',
                    display: 'flex',
                    flexDirection: 'column',
                    justifyContent: 'space-between',
                    boxShadow: '0 1px 3px rgba(0,0,0,0.04)'
                  }}
                >
                  <div>
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '0.5rem', gap: '0.4rem', flexWrap: 'wrap' }}>
                      <span className="category-tag tag-recruitment" style={{ fontSize: '0.7rem' }}>
                        {opp.sourceAgency} &bull; {opp.category}
                      </span>
                      <span style={{
                        fontSize: '0.74rem',
                        fontWeight: 800,
                        padding: '0.2rem 0.55rem',
                        borderRadius: '999px',
                        background: badge.bg,
                        color: badge.color,
                        border: `1px solid ${badge.border}`,
                        display: 'inline-flex',
                        alignItems: 'center',
                        gap: '0.3rem'
                      }}>
                        {item.eligible ? <CheckCircle2 size={13} /> : <AlertTriangle size={13} />}
                        {badge.label}
                      </span>
                    </div>

                    <h4 style={{ fontSize: '0.96rem', fontWeight: 700, color: '#0f172a', marginBottom: '0.25rem' }}>
                      {opp.title}
                    </h4>
                    <p style={{ fontSize: '0.8rem', color: '#475569', marginBottom: '0.45rem' }}>
                      {opp.organization}
                    </p>

                    <div style={{ display: 'flex', gap: '0.75rem', fontSize: '0.75rem', color: '#64748b', marginBottom: '0.6rem', flexWrap: 'wrap' }}>
                      <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.25rem' }}>
                        <MapPin size={12} /> {opp.location}
                      </span>
                      <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.25rem' }}>
                        <Calendar size={12} /> {opp.deadlineUndisclosed ? 'Window Open (TBA)' : opp.deadline}
                      </span>
                    </div>

                    {item.matchedSkills && item.matchedSkills.length > 0 && (
                      <div style={{ display: 'flex', gap: '0.3rem', flexWrap: 'wrap', marginBottom: '0.55rem' }}>
                        {item.matchedSkills.map((sk, idx) => (
                          <span key={idx} style={{
                            fontSize: '0.68rem',
                            fontWeight: 700,
                            background: '#eff6ff',
                            color: '#1d4ed8',
                            padding: '0.12rem 0.45rem',
                            borderRadius: '4px',
                            border: '1px solid #bfdbfe'
                          }}>
                            +{sk}
                          </span>
                        ))}
                      </div>
                    )}

                    <div style={{ background: item.eligible ? '#f0fdf4' : '#fef2f2', padding: '0.65rem 0.85rem', borderRadius: '8px', fontSize: '0.76rem' }}>
                      {item.matchReasons && item.matchReasons.length > 0 && (
                        <ul style={{ color: '#166534', paddingLeft: '1rem', marginBottom: item.mismatchReasons?.length ? '0.35rem' : 0 }}>
                          {item.matchReasons.slice(0, 3).map((r, idx) => <li key={idx}>{r}</li>)}
                        </ul>
                      )}
                      {item.mismatchReasons && item.mismatchReasons.length > 0 && (
                        <ul style={{ color: '#991b1b', paddingLeft: '1rem' }}>
                          {item.mismatchReasons.map((r, idx) => <li key={idx}>{r}</li>)}
                        </ul>
                      )}
                    </div>
                  </div>

                  <div style={{ marginTop: '1rem', display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '0.5rem' }}>
                    {onToggleBookmark && (
                      <button
                        className={`tab-btn ${bookmarked ? 'active' : ''}`}
                        style={{ fontSize: '0.75rem', padding: '0.35rem 0.7rem' }}
                        onClick={() => onToggleBookmark(opp)}
                      >
                        <Bookmark size={13} fill={bookmarked ? 'currentColor' : 'none'} />
                        <span>{bookmarked ? 'Tracked' : 'Track'}</span>
                      </button>
                    )}

                    <div style={{ display: 'flex', gap: '0.4rem' }}>
                      <a
                        href={opp.directApplyUrl || opp.officialUrl}
                        target="_blank"
                        rel="noopener noreferrer"
                        className="opp-apply-btn"
                        style={{ fontSize: '0.75rem', padding: '0.35rem 0.7rem' }}
                      >
                        <ExternalLink size={12} />
                        <span>Portal</span>
                      </a>
                      <button
                        className="opp-primary-btn"
                        style={{ fontSize: '0.75rem', padding: '0.4rem 0.8rem' }}
                        onClick={() => onSelectOpportunity(opp)}
                      >
                        Details
                      </button>
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        </div>
      )}
    </div>
  );
}
