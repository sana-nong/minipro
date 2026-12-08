const API_BASE = 'http://localhost:8081/api';

export async function fetchOpportunities(filters = {}) {
  const params = new URLSearchParams();
  if (filters.query) params.append('query', filters.query);
  if (filters.category && filters.category !== 'ALL') params.append('category', filters.category);
  if (filters.qualification && filters.qualification !== 'ALL') params.append('qualification', filters.qualification);
  if (filters.location && filters.location !== 'ALL') params.append('location', filters.location);
  if (filters.status && filters.status !== 'ALL') params.append('status', filters.status);
  if (filters.closingInDays) params.append('closingInDays', filters.closingInDays);
  if (filters.maxAge) params.append('maxAge', filters.maxAge);
  if (filters.userPercentage) params.append('userPercentage', filters.userPercentage);
  if (filters.newlySynced) params.append('newlySynced', 'true');
  if (filters.liveOnly) params.append('liveOnly', 'true');
  if (filters.sortBy) params.append('sortBy', filters.sortBy);
  if (filters.sortDirection) params.append('sortDirection', filters.sortDirection);

  const res = await fetch(`${API_BASE}/opportunities?${params.toString()}`);
  if (!res.ok) throw new Error('Failed to fetch opportunities');
  return res.json();
}

export async function fetchOpportunityById(id) {
  const res = await fetch(`${API_BASE}/opportunities/${id}`);
  if (!res.ok) throw new Error('Failed to fetch opportunity');
  return res.json();
}

export async function fetchStats() {
  const res = await fetch(`${API_BASE}/opportunities/stats`);
  if (!res.ok) throw new Error('Failed to fetch stats');
  return res.json();
}

export async function fetchSources() {
  const res = await fetch(`${API_BASE}/aggregation/sources`);
  if (!res.ok) throw new Error('Failed to fetch sources');
  return res.json();
}

export async function triggerSyncAll() {
  const res = await fetch(`${API_BASE}/aggregation/sync-all`, {
    method: 'POST'
  });
  if (!res.ok) throw new Error('Aggregation failed');
  return res.json();
}

export async function triggerSyncSource(sourceId) {
  const res = await fetch(`${API_BASE}/aggregation/sync/${sourceId}`, {
    method: 'POST'
  });
  if (!res.ok) throw new Error('Source sync failed');
  return res.json();
}

export async function checkEligibility(opportunityId, candidateProfile) {
  const res = await fetch(`${API_BASE}/opportunities/${opportunityId}/check-eligibility`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(candidateProfile)
  });
  if (!res.ok) throw new Error('Failed to evaluate eligibility');
  return res.json();
}

export async function recommendOpportunities(profile) {
  const res = await fetch(`${API_BASE}/opportunities/recommend`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(profile)
  });
  if (!res.ok) throw new Error('Failed to generate recommendations');
  return res.json();
}

export async function fetchBookmarks(userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/tracker/bookmarks?userIdentifier=${encodeURIComponent(userIdentifier)}`);
  if (!res.ok) throw new Error('Failed to fetch bookmarks');
  return res.json();
}

export async function addBookmark(opportunityId, notes = '', userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/tracker/bookmark`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ opportunityId, userIdentifier, notes })
  });
  if (!res.ok) throw new Error('Failed to bookmark opportunity');
  return res.json();
}

export async function updateBookmark(bookmarkId, status, notes, customReminderDays) {
  const payload = {};
  if (status !== undefined) payload.status = status;
  if (notes !== undefined) payload.notes = notes;
  if (customReminderDays !== undefined) payload.customReminderDays = customReminderDays;

  const res = await fetch(`${API_BASE}/tracker/bookmark/${bookmarkId}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload)
  });
  if (!res.ok) throw new Error('Failed to update bookmark');
  return res.json();
}

export async function removeBookmark(opportunityId, userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/tracker/bookmark/${opportunityId}?userIdentifier=${encodeURIComponent(userIdentifier)}`, {
    method: 'DELETE'
  });
  if (!res.ok) throw new Error('Failed to remove bookmark');
}

export async function fetchNotifications(userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/notifications?userIdentifier=${encodeURIComponent(userIdentifier)}`);
  if (!res.ok) throw new Error('Failed to fetch notifications');
  return res.json();
}

export async function refreshNotifications(userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/notifications/refresh?userIdentifier=${encodeURIComponent(userIdentifier)}`, {
    method: 'POST'
  });
  if (!res.ok) throw new Error('Failed to refresh notifications');
  return res.json();
}

export async function markNotificationRead(id) {
  const res = await fetch(`${API_BASE}/notifications/mark-read/${id}`, { method: 'POST' });
  if (!res.ok) throw new Error('Failed to mark read');
}

export async function markAllNotificationsRead(userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/notifications/mark-all-read?userIdentifier=${encodeURIComponent(userIdentifier)}`, {
    method: 'POST'
  });
  if (!res.ok) throw new Error('Failed to mark all read');
}

export async function fetchNotificationPreferences(userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/notifications/preferences?userIdentifier=${encodeURIComponent(userIdentifier)}`);
  if (!res.ok) throw new Error('Failed to fetch reminder preferences');
  return res.json();
}

export async function updateNotificationPreferences(preference, userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/notifications/preferences?userIdentifier=${encodeURIComponent(userIdentifier)}`, {
    method: 'PUT',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(preference)
  });
  if (!res.ok) throw new Error('Failed to update reminder preferences');
  return res.json();
}

export async function fetchDigestPreview(userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/notifications/digest-preview?userIdentifier=${encodeURIComponent(userIdentifier)}`);
  if (!res.ok) throw new Error('Failed to load digest preview');
  return res.json();
}

export async function fetchEmailStatus() {
  const res = await fetch(`${API_BASE}/notifications/email-status`);
  if (!res.ok) throw new Error('Failed to check email status');
  return res.json();
}

export async function saveRuntimeSmtpConfig(smtpConfig) {
  const res = await fetch(`${API_BASE}/notifications/smtp-config`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(smtpConfig)
  });
  if (!res.ok) throw new Error('Failed to configure SMTP sender');
  return res.json();
}

export async function sendNotificationEmailNow(emailAddress, userIdentifier = 'student@sit.ac.in') {
  const res = await fetch(`${API_BASE}/notifications/send-email?userIdentifier=${encodeURIComponent(userIdentifier)}`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ emailAddress })
  });
  if (!res.ok) throw new Error('Failed to dispatch email');
  return res.json();
}
