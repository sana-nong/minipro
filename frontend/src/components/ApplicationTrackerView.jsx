import React, { useState, useEffect } from 'react';
import { BookmarkCheck, Clock, ExternalLink, Trash2, Calendar, Bell, Mail, CheckCircle2, Save, Send, Settings } from 'lucide-react';
import {
  updateBookmark,
  removeBookmark,
  fetchNotificationPreferences,
  updateNotificationPreferences,
  fetchDigestPreview,
  fetchEmailStatus,
  saveRuntimeSmtpConfig,
  sendNotificationEmailNow
} from '../services/api';

const STAGES = [
  { key: 'BOOKMARKED', label: 'Saved / Reviewing' },
  { key: 'APPLIED', label: 'Application Submitted' },
  { key: 'INTERVIEW_SCHEDULED', label: 'Exam / Interview Scheduled' },
  { key: 'COMPLETED', label: 'Completed / Selected' }
];

export default function ApplicationTrackerView({ bookmarks, onRefreshBookmarks, onRefreshNotifications }) {
  const [updatingId, setUpdatingId] = useState(null);
  const [editingNotes, setEditingNotes] = useState({});
  const [prefs, setPrefs] = useState({
    reminderDaysBefore: 7,
    urgentThresholdDays: 3,
    emailAddress: 'student@sit.ac.in',
    emailDigestEnabled: true,
    notifyOnNewSync: true
  });
  const [savingPrefs, setSavingPrefs] = useState(false);
  const [prefsSavedMsg, setPrefsSavedMsg] = useState('');
  const [digest, setDigest] = useState(null);
  const [emailStatus, setEmailStatus] = useState({ configured: false, host: 'smtp.gmail.com', port: 587, senderEmail: '' });
  const [showSmtpSetup, setShowSmtpSetup] = useState(false);
  const [smtpForm, setSmtpForm] = useState({ host: 'smtp.gmail.com', port: 587, username: '', password: '' });
  const [sendingEmail, setSendingEmail] = useState(false);
  const [emailResultMsg, setEmailResultMsg] = useState(null);

  useEffect(() => {
    loadPrefsAndDigest();
  }, [bookmarks]);

  const loadPrefsAndDigest = async () => {
    try {
      const [p, d, eStatus] = await Promise.all([
        fetchNotificationPreferences(),
        fetchDigestPreview(),
        fetchEmailStatus()
      ]);
      setPrefs(p);
      setDigest(d);
      setEmailStatus(eStatus);
    } catch (err) {
      console.error(err);
    }
  };

  const handleStageChange = async (bookmarkId, newStage, currentNotes, reminderDays) => {
    setUpdatingId(bookmarkId);
    try {
      await updateBookmark(bookmarkId, newStage, currentNotes, reminderDays);
      if (onRefreshBookmarks) await onRefreshBookmarks();
      if (onRefreshNotifications) await onRefreshNotifications();
    } catch (err) {
      console.error(err);
    } finally {
      setUpdatingId(null);
    }
  };

  const handleSaveNotes = async (bm) => {
    setUpdatingId(bm.id);
    try {
      const noteText = editingNotes[bm.id] !== undefined ? editingNotes[bm.id] : bm.notes;
      await updateBookmark(bm.id, bm.status, noteText, bm.customReminderDays);
      if (onRefreshBookmarks) await onRefreshBookmarks();
    } catch (err) {
      console.error(err);
    } finally {
      setUpdatingId(null);
    }
  };

  const handleDelete = async (opportunityId) => {
    if (!window.confirm('Remove from tracked applications?')) return;
    try {
      await removeBookmark(opportunityId);
      if (onRefreshBookmarks) await onRefreshBookmarks();
      if (onRefreshNotifications) await onRefreshNotifications();
    } catch (err) {
      console.error(err);
    }
  };

  const handleSavePreferences = async (e) => {
    e.preventDefault();
    setSavingPrefs(true);
    setPrefsSavedMsg('');
    try {
      const updated = await updateNotificationPreferences(prefs);
      setPrefs(updated);
      const d = await fetchDigestPreview();
      setDigest(d);
      if (onRefreshNotifications) await onRefreshNotifications();
      setPrefsSavedMsg('Reminder preferences saved & alerts refreshed!');
      setTimeout(() => setPrefsSavedMsg(''), 4000);
    } catch (err) {
      console.error(err);
    } finally {
      setSavingPrefs(false);
    }
  };

  const handleSaveSmtp = async (e) => {
    e.preventDefault();
    try {
      const status = await saveRuntimeSmtpConfig(smtpForm);
      setEmailStatus(status);
      setShowSmtpSetup(false);
      setSmtpForm(f => ({ ...f, password: '' }));
      setEmailResultMsg({ ok: true, text: `SMTP sender connected (${status.senderEmail}). You can now send live emails!` });
    } catch (err) {
      setEmailResultMsg({ ok: false, text: err.message });
    }
  };

  const handleSendEmailNow = async () => {
    setSendingEmail(true);
    setEmailResultMsg(null);
    try {
      const res = await sendNotificationEmailNow(prefs.emailAddress);
      setEmailResultMsg({ ok: Boolean(res.sent), text: res.message });
      if (!res.configured) {
        setShowSmtpSetup(true);
      }
    } catch (err) {
      setEmailResultMsg({ ok: false, text: err.message });
    } finally {
      setSendingEmail(false);
    }
  };

  const stageCounts = STAGES.reduce((acc, s) => {
    acc[s.key] = (bookmarks || []).filter(b => b.status === s.key).length;
    return acc;
  }, {});

  return (
    <div style={{ display: 'flex', flexDirection: 'column', gap: '1.5rem' }}>
      {/* Header + Pipeline Stage Breakdown */}
      <div style={{
        background: 'white',
        border: '1px solid #cbd5e1',
        borderRadius: '12px',
        padding: '1.5rem',
        boxShadow: '0 1px 3px rgba(0,0,0,0.05)'
      }}>
        <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '1rem', marginBottom: '1rem' }}>
          <div>
            <h2 style={{ fontSize: '1.25rem', fontWeight: 800, color: '#0f172a', display: 'flex', alignItems: 'center', gap: '0.5rem' }}>
              <BookmarkCheck size={22} color="#1e3a8a" />
              Candidate Application Pipeline &amp; Automated Deadline Reminders (Objective 4)
            </h2>
            <p style={{ fontSize: '0.85rem', color: '#64748b', marginTop: '0.2rem' }}>
              Bookmark target notifications, track application lifecycle stages, set custom deadline alert thresholds, and inspect your automated reminder digest.
            </p>
          </div>
          <span className="demo-pill" style={{ background: '#dbeafe', color: '#1e40af', padding: '0.4rem 0.85rem', fontWeight: 700 }}>
            {bookmarks ? bookmarks.length : 0} Tracked Applications
          </span>
        </div>

        <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(160px, 1fr))', gap: '0.75rem' }}>
          {STAGES.map(s => (
            <div key={s.key} style={{ background: '#f8fafc', border: '1px solid #e2e8f0', borderRadius: '8px', padding: '0.75rem 1rem' }}>
              <div style={{ fontSize: '0.72rem', fontWeight: 700, color: '#64748b', textTransform: 'uppercase' }}>{s.label}</div>
              <div style={{ fontSize: '1.35rem', fontWeight: 800, color: '#1e3a8a', marginTop: '0.15rem' }}>{stageCounts[s.key] || 0}</div>
            </div>
          ))}
        </div>
      </div>

      {/* Tracked Applications List */}
      {bookmarks && bookmarks.length > 0 ? (
        <div style={{ display: 'flex', flexDirection: 'column', gap: '1rem' }}>
          {bookmarks.map((bm) => {
            const opp = bm.opportunity;
            if (!opp) return null;
            const daysLeft = opp.daysRemaining ?? 0;
            const isUrgent = !opp.deadlineUndisclosed && daysLeft >= 0 && daysLeft <= (bm.customReminderDays || 7);

            return (
              <div
                key={bm.id}
                style={{
                  background: 'white',
                  border: `1px solid ${isUrgent ? '#fca5a5' : '#e2e8f0'}`,
                  borderRadius: '12px',
                  padding: '1.25rem 1.5rem',
                  display: 'flex',
                  justifyContent: 'space-between',
                  alignItems: 'flex-start',
                  flexWrap: 'wrap',
                  gap: '1rem',
                  boxShadow: '0 1px 3px rgba(0,0,0,0.04)'
                }}
              >
                <div style={{ flex: 1, minWidth: '280px' }}>
                  <div style={{ display: 'flex', alignItems: 'center', gap: '0.5rem', marginBottom: '0.35rem', flexWrap: 'wrap' }}>
                    <span className="category-tag tag-recruitment" style={{ fontSize: '0.7rem' }}>
                      {opp.sourceAgency} &bull; {opp.category}
                    </span>
                    {isUrgent && (
                      <span style={{ fontSize: '0.7rem', fontWeight: 800, background: '#fef2f2', color: '#b91c1c', border: '1px solid #fecaca', padding: '0.12rem 0.45rem', borderRadius: '999px', display: 'inline-flex', alignItems: 'center', gap: '0.25rem' }}>
                        <Clock size={11} /> Reminder Active ({daysLeft === 0 ? 'Closes Today' : `${daysLeft}d left`})
                      </span>
                    )}
                    <span style={{ fontSize: '0.75rem', color: '#64748b', fontWeight: 600 }}>
                      {opp.organization}
                    </span>
                  </div>

                  <h3 style={{ fontSize: '1rem', fontWeight: 700, color: '#0f172a', marginBottom: '0.4rem' }}>
                    {opp.title}
                  </h3>

                  <div style={{ display: 'flex', gap: '1rem', fontSize: '0.8rem', color: '#64748b', flexWrap: 'wrap', marginBottom: '0.6rem' }}>
                    <span style={{ display: 'inline-flex', alignItems: 'center', gap: '0.3rem' }}>
                      <Calendar size={13} />
                      {opp.deadlineUndisclosed ? (
                        <span>Deadline: <strong style={{ color: '#047857' }}>Window Open (TBA)</strong></span>
                      ) : (
                        <span>Deadline: <strong>{opp.deadline}</strong> ({opp.daysRemaining} days left)</span>
                      )}
                    </span>
                    <span>Qualification: {opp.qualification}</span>
                  </div>

                  <div style={{ display: 'flex', gap: '0.4rem', alignItems: 'center', maxWidth: '520px' }}>
                    <input
                      type="text"
                      className="filter-select"
                      style={{ flex: 1, fontSize: '0.78rem', padding: '0.35rem 0.6rem' }}
                      placeholder="Add personal checklist or application notes..."
                      value={editingNotes[bm.id] !== undefined ? editingNotes[bm.id] : (bm.notes || '')}
                      onChange={(e) => setEditingNotes(prev => ({ ...prev, [bm.id]: e.target.value }))}
                    />
                    <button
                      className="opp-icon-btn"
                      onClick={() => handleSaveNotes(bm)}
                      disabled={updatingId === bm.id}
                      title="Save note"
                    >
                      <Save size={14} />
                    </button>
                  </div>
                </div>

                {/* Pipeline Stage & Reminder Threshold */}
                <div style={{ display: 'flex', alignItems: 'center', gap: '0.65rem', flexWrap: 'wrap' }}>
                  <div>
                    <label style={{ fontSize: '0.72rem', fontWeight: 600, color: '#64748b', display: 'block', marginBottom: '0.2rem' }}>
                      Application Stage
                    </label>
                    <select
                      className="filter-select"
                      style={{ fontSize: '0.8rem', padding: '0.4rem 0.65rem' }}
                      value={bm.status}
                      disabled={updatingId === bm.id}
                      onChange={(e) => handleStageChange(bm.id, e.target.value, bm.notes, bm.customReminderDays)}
                    >
                      {STAGES.map(s => (
                        <option key={s.key} value={s.key}>{s.label}</option>
                      ))}
                    </select>
                  </div>

                  <div>
                    <label style={{ fontSize: '0.72rem', fontWeight: 600, color: '#64748b', display: 'block', marginBottom: '0.2rem' }}>
                      Remind Before
                    </label>
                    <select
                      className="filter-select"
                      style={{ fontSize: '0.8rem', padding: '0.4rem 0.65rem' }}
                      value={bm.customReminderDays || 7}
                      disabled={updatingId === bm.id}
                      onChange={(e) => handleStageChange(bm.id, bm.status, bm.notes, Number(e.target.value))}
                    >
                      <option value={1}>1 Day Before</option>
                      <option value={3}>3 Days Before</option>
                      <option value={7}>7 Days Before</option>
                      <option value={14}>14 Days Before</option>
                    </select>
                  </div>

                  <a
                    href={opp.directApplyUrl || opp.officialUrl}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="opp-icon-btn"
                    title="Open official portal"
                  >
                    <ExternalLink size={16} />
                  </a>

                  <button
                    className="opp-icon-btn"
                    onClick={() => handleDelete(opp.id)}
                    title="Remove from tracking"
                    style={{ color: '#ef4444' }}
                  >
                    <Trash2 size={16} />
                  </button>
                </div>
              </div>
            );
          })}
        </div>
      ) : (
        <div className="empty-state">
          <BookmarkCheck className="empty-state-icon" />
          <h3 style={{ fontSize: '1.1rem', fontWeight: 700, color: '#0f172a' }}>No Applications Tracked Yet</h3>
          <p style={{ fontSize: '0.85rem', color: '#64748b', marginTop: '0.3rem' }}>
            Bookmark any opportunity from Browse or Profile Recommendations to track its application stage and receive deadline reminders.
          </p>
        </div>
      )}

      {/* Deadline Reminder Configuration & Automated Digest Preview */}
      <div style={{ display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(340px, 1fr))', gap: '1.25rem' }}>
        <div style={{ background: 'white', border: '1px solid #cbd5e1', borderRadius: '12px', padding: '1.25rem' }}>
          <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '0.5rem', marginBottom: '0.75rem' }}>
            <h3 style={{ fontSize: '1rem', fontWeight: 800, color: '#0f172a', display: 'flex', alignItems: 'center', gap: '0.45rem', margin: 0 }}>
              <Bell size={18} color="#1e3a8a" />
              Deadline Notification Preferences
            </h3>
            <button
              type="button"
              onClick={() => setShowSmtpSetup(prev => !prev)}
              style={{
                fontSize: '0.72rem',
                fontWeight: 700,
                padding: '0.25rem 0.6rem',
                borderRadius: '6px',
                border: `1px solid ${emailStatus.configured ? '#86efac' : '#cbd5e1'}`,
                background: emailStatus.configured ? '#dcfce7' : '#f8fafc',
                color: emailStatus.configured ? '#166534' : '#334155',
                display: 'inline-flex',
                alignItems: 'center',
                gap: '0.3rem',
                cursor: 'pointer'
              }}
            >
              <Settings size={12} />
              {emailStatus.configured ? `SMTP Active: ${emailStatus.senderEmail}` : 'Configure Gmail SMTP'}
            </button>
          </div>

          {showSmtpSetup && (
            <form onSubmit={handleSaveSmtp} style={{ background: '#f8fafc', border: '1px solid #cbd5e1', borderRadius: '8px', padding: '0.85rem', marginBottom: '0.85rem', display: 'flex', flexDirection: 'column', gap: '0.55rem' }}>
              <div style={{ fontSize: '0.75rem', fontWeight: 700, color: '#1e3a8a' }}>
                SMTP Mail Sender Setup (Gmail: enable 2FA &amp; create a 16-char Google App Password)
              </div>
              <div style={{ display: 'grid', gridTemplateColumns: '2fr 1fr', gap: '0.5rem' }}>
                <input
                  type="text"
                  className="filter-select"
                  placeholder="SMTP Host (smtp.gmail.com)"
                  value={smtpForm.host}
                  onChange={(e) => setSmtpForm(f => ({ ...f, host: e.target.value }))}
                  required
                />
                <input
                  type="number"
                  className="filter-select"
                  placeholder="Port (587)"
                  value={smtpForm.port}
                  onChange={(e) => setSmtpForm(f => ({ ...f, port: Number(e.target.value) }))}
                  required
                />
              </div>
              <input
                type="email"
                className="filter-select"
                placeholder="Sender Gmail / SMTP Username"
                value={smtpForm.username}
                onChange={(e) => setSmtpForm(f => ({ ...f, username: e.target.value }))}
                required
              />
              <input
                type="password"
                className="filter-select"
                placeholder="16-character Gmail App Password"
                value={smtpForm.password}
                onChange={(e) => setSmtpForm(f => ({ ...f, password: e.target.value }))}
                required
              />
              <div style={{ display: 'flex', gap: '0.5rem' }}>
                <button type="submit" className="opp-primary-btn" style={{ fontSize: '0.78rem', padding: '0.4rem 0.75rem' }}>
                  Connect SMTP Sender
                </button>
                <button type="button" className="opp-icon-btn" onClick={() => setShowSmtpSetup(false)} style={{ fontSize: '0.78rem', padding: '0.4rem 0.75rem' }}>
                  Cancel
                </button>
              </div>
            </form>
          )}

          <form onSubmit={handleSavePreferences} style={{ display: 'flex', flexDirection: 'column', gap: '0.75rem' }}>
            <div>
              <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Candidate Alert Email</label>
              <input
                type="email"
                className="filter-select"
                style={{ width: '100%', marginTop: '0.2rem' }}
                value={prefs.emailAddress || ''}
                onChange={(e) => setPrefs(p => ({ ...p, emailAddress: e.target.value }))}
              />
            </div>
            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '0.75rem' }}>
              <div>
                <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Tracked Reminder Window</label>
                <select
                  className="filter-select"
                  style={{ width: '100%', marginTop: '0.2rem' }}
                  value={prefs.reminderDaysBefore}
                  onChange={(e) => setPrefs(p => ({ ...p, reminderDaysBefore: Number(e.target.value) }))}
                >
                  <option value={3}>3 Days Before</option>
                  <option value={7}>7 Days Before</option>
                  <option value={14}>14 Days Before</option>
                </select>
              </div>
              <div>
                <label style={{ fontSize: '0.75rem', fontWeight: 700, color: '#475569' }}>Urgent Portal Threshold</label>
                <select
                  className="filter-select"
                  style={{ width: '100%', marginTop: '0.2rem' }}
                  value={prefs.urgentThresholdDays}
                  onChange={(e) => setPrefs(p => ({ ...p, urgentThresholdDays: Number(e.target.value) }))}
                >
                  <option value={2}>2 Days Left</option>
                  <option value={3}>3 Days Left</option>
                  <option value={5}>5 Days Left</option>
                  <option value={7}>7 Days Left</option>
                </select>
              </div>
            </div>
            <label style={{ display: 'flex', alignItems: 'center', gap: '0.45rem', fontSize: '0.8rem', color: '#334155' }}>
              <input
                type="checkbox"
                checked={!!prefs.emailDigestEnabled}
                onChange={(e) => setPrefs(p => ({ ...p, emailDigestEnabled: e.target.checked }))}
              />
              Automatically send scheduled deadline &amp; new-opening emails
            </label>
            <label style={{ display: 'flex', alignItems: 'center', gap: '0.45rem', fontSize: '0.8rem', color: '#334155' }}>
              <input
                type="checkbox"
                checked={!!prefs.notifyOnNewSync}
                onChange={(e) => setPrefs(p => ({ ...p, notifyOnNewSync: e.target.checked }))}
              />
              Alert me automatically when crawler discovers new openings
            </label>
            <div style={{ display: 'flex', alignItems: 'center', gap: '0.6rem', flexWrap: 'wrap' }}>
              <button type="submit" className="opp-primary-btn" disabled={savingPrefs}>
                {savingPrefs ? 'Saving...' : 'Save Reminder Settings'}
              </button>
              <button
                type="button"
                className="sync-quick-btn"
                onClick={handleSendEmailNow}
                disabled={sendingEmail}
                style={{ padding: '0.55rem 0.9rem', fontSize: '0.82rem' }}
              >
                <Send size={14} />
                {sendingEmail ? 'Sending Email...' : 'Send Digest Email Now'}
              </button>
              {prefsSavedMsg && (
                <span style={{ fontSize: '0.78rem', fontWeight: 700, color: '#15803d', display: 'inline-flex', alignItems: 'center', gap: '0.25rem' }}>
                  <CheckCircle2 size={14} /> {prefsSavedMsg}
                </span>
              )}
            </div>
            {emailResultMsg && (
              <div style={{
                padding: '0.55rem 0.75rem',
                borderRadius: '8px',
                fontSize: '0.78rem',
                fontWeight: 600,
                background: emailResultMsg.ok ? '#f0fdf4' : '#fef2f2',
                border: `1px solid ${emailResultMsg.ok ? '#bbf7d0' : '#fecaca'}`,
                color: emailResultMsg.ok ? '#166534' : '#991b1b'
              }}>
                {emailResultMsg.text}
              </div>
            )}
          </form>
        </div>

        {/* Scheduled Daily Digest Preview */}
        <div style={{ background: 'white', border: '1px solid #cbd5e1', borderRadius: '12px', padding: '1.25rem' }}>
          <h3 style={{ fontSize: '1rem', fontWeight: 800, color: '#0f172a', display: 'flex', alignItems: 'center', gap: '0.45rem', marginBottom: '0.5rem' }}>
            <Mail size={18} color="#1e3a8a" />
            Automated Deadline Digest Preview
          </h3>
          {digest ? (
            <div style={{ fontSize: '0.8rem', color: '#334155' }}>
              <p style={{ color: '#64748b', marginBottom: '0.6rem' }}>
                Scheduled Dispatch for <strong>{digest.recipientEmail}</strong> &bull; Date: {digest.generatedAt}
              </p>
              <div style={{ background: '#f8fafc', border: '1px solid #e2e8f0', borderRadius: '8px', padding: '0.75rem', maxHeight: '220px', overflowY: 'auto' }}>
                <strong style={{ color: '#991b1b', display: 'block', marginBottom: '0.35rem' }}>
                  Urgent Closing Within {Math.max(digest.reminderWindowDays, 10)} Days ({digest.urgentClosingCount}):
                </strong>
                {digest.urgentOpportunities && digest.urgentOpportunities.length > 0 ? (
                  <ul style={{ paddingLeft: '1rem', display: 'flex', flexDirection: 'column', gap: '0.35rem' }}>
                    {digest.urgentOpportunities.map((u, idx) => (
                      <li key={idx}>
                        <strong>[{u.agency}]</strong> {u.title} — <span style={{ color: '#b91c1c', fontWeight: 700 }}>{u.deadline} ({u.daysRemaining}d left)</span>
                      </li>
                    ))}
                  </ul>
                ) : (
                  <p style={{ color: '#64748b' }}>No urgent openings closing within the current threshold.</p>
                )}
              </div>
            </div>
          ) : (
            <p style={{ fontSize: '0.8rem', color: '#64748b' }}>Loading reminder digest...</p>
          )}
        </div>
      </div>
    </div>
  );
}
