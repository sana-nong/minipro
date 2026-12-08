package com.sit.govopp.service;

import com.sit.govopp.entity.ApplicationBookmark;
import com.sit.govopp.entity.NotificationAlert;
import com.sit.govopp.entity.Opportunity;
import com.sit.govopp.entity.OpportunityStatus;
import com.sit.govopp.entity.ReminderPreference;
import com.sit.govopp.repository.ApplicationBookmarkRepository;
import com.sit.govopp.repository.NotificationAlertRepository;
import com.sit.govopp.repository.OpportunityRepository;
import com.sit.govopp.repository.ReminderPreferenceRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

@Service
public class NotificationService {

    private static final Logger log = LoggerFactory.getLogger(NotificationService.class);
    public static final String DEFAULT_USER = "student@sit.ac.in";

    private final NotificationAlertRepository alertRepository;
    private final ReminderPreferenceRepository prefRepository;
    private final OpportunityRepository opportunityRepository;
    private final ApplicationBookmarkRepository bookmarkRepository;
    private final EmailNotificationService emailNotificationService;

    public NotificationService(NotificationAlertRepository alertRepository,
                               ReminderPreferenceRepository prefRepository,
                               OpportunityRepository opportunityRepository,
                               ApplicationBookmarkRepository bookmarkRepository,
                               EmailNotificationService emailNotificationService) {
        this.alertRepository = alertRepository;
        this.prefRepository = prefRepository;
        this.opportunityRepository = opportunityRepository;
        this.bookmarkRepository = bookmarkRepository;
        this.emailNotificationService = emailNotificationService;
    }

    @Scheduled(fixedDelayString = "1800000", initialDelay = 20000)
    public void scheduledDeadlineCheck() {
        log.info("Running scheduled deadline reminder check (Objective 4)...");
        List<ReminderPreference> prefs = prefRepository.findAll();
        if (prefs.isEmpty()) {
            generateAlertsForUser(DEFAULT_USER);
            dispatchScheduledEmailIfDue(DEFAULT_USER);
            return;
        }
        for (ReminderPreference p : prefs) {
            generateAlertsForUser(p.getUserIdentifier());
            dispatchScheduledEmailIfDue(p.getUserIdentifier());
        }
    }

    @Transactional
    public ReminderPreference getOrCreatePreference(String userIdentifier) {
        String user = normalizeUser(userIdentifier);
        return prefRepository.findByUserIdentifier(user).orElseGet(() -> {
            ReminderPreference pref = new ReminderPreference();
            pref.setUserIdentifier(user);
            pref.setEmailAddress(user);
            return prefRepository.save(pref);
        });
    }

    @Transactional
    public ReminderPreference updatePreference(String userIdentifier, ReminderPreference incoming) {
        ReminderPreference pref = getOrCreatePreference(userIdentifier);
        if (incoming.getReminderDaysBefore() != null) pref.setReminderDaysBefore(incoming.getReminderDaysBefore());
        if (incoming.getUrgentThresholdDays() != null) pref.setUrgentThresholdDays(incoming.getUrgentThresholdDays());
        if (incoming.getNotifyOnNewSync() != null) pref.setNotifyOnNewSync(incoming.getNotifyOnNewSync());
        if (incoming.getNotifyOnProfileMatch() != null) pref.setNotifyOnProfileMatch(incoming.getNotifyOnProfileMatch());
        if (incoming.getEmailDigestEnabled() != null) pref.setEmailDigestEnabled(incoming.getEmailDigestEnabled());
        if (incoming.getEmailAddress() != null && !incoming.getEmailAddress().isBlank()) pref.setEmailAddress(incoming.getEmailAddress().trim());
        if (incoming.getPreferredQualification() != null) pref.setPreferredQualification(incoming.getPreferredQualification());
        if (incoming.getPreferredKeywords() != null) pref.setPreferredKeywords(incoming.getPreferredKeywords());
        ReminderPreference saved = prefRepository.save(pref);
        generateAlertsForUser(pref.getUserIdentifier());
        return saved;
    }

    @Transactional
    public List<NotificationAlert> generateAlertsForUser(String userIdentifier) {
        String user = normalizeUser(userIdentifier);
        ReminderPreference pref = getOrCreatePreference(user);
        LocalDate today = LocalDate.now();

        // 1. Check Bookmarked / Tracked Applications for personalized deadline reminders
        List<ApplicationBookmark> bookmarks = bookmarkRepository.findByUserIdentifierOrderByCreatedAtDesc(user);
        for (ApplicationBookmark bm : bookmarks) {
            Opportunity opp = bm.getOpportunity();
            if (opp == null || Boolean.TRUE.equals(opp.getDeadlineUndisclosed()) || opp.getDeadline() == null) continue;
            if ("COMPLETED".equalsIgnoreCase(bm.getStatus())) continue;

            long daysLeft = ChronoUnit.DAYS.between(today, opp.getDeadline());
            int threshold = bm.getCustomReminderDays() != null ? bm.getCustomReminderDays() : pref.getReminderDaysBefore();
            if (daysLeft >= 0 && daysLeft <= threshold) {
                String urgency = daysLeft == 0 ? "CLOSES TODAY" : (daysLeft <= 2 ? "CLOSING IN " + daysLeft + " DAY(S)" : daysLeft + " days remaining");
                String key = "BOOKMARK-" + user + "-" + opp.getId() + "-" + opp.getDeadline();
                String msg = "Tracked Application Reminder (" + bm.getStatus() + "): " + opp.getTitle() + " [" + urgency + " — Deadline: " + opp.getDeadline() + "].";
                createAlertIfAbsent(user, opp, "DEADLINE_REMINDER", msg, daysLeft, key);
            }
        }

        // 2. Check All Active Opportunities closing urgently within urgentThresholdDays
        List<Opportunity> allOpps = opportunityRepository.findAll();
        int urgentDays = pref.getUrgentThresholdDays();
        for (Opportunity opp : allOpps) {
            opp.refreshStatus();
            if (Boolean.TRUE.equals(opp.getDeadlineUndisclosed()) || opp.getDeadline() == null) continue;
            long daysLeft = ChronoUnit.DAYS.between(today, opp.getDeadline());

            if (daysLeft >= 0 && daysLeft <= Math.max(urgentDays, 7)) {
                String key = "URGENT-" + user + "-" + opp.getId() + "-" + opp.getDeadline();
                String timing = daysLeft == 0 ? "Closes Today!" : "Closes in " + daysLeft + " day(s) (" + opp.getDeadline() + ")";
                String msg = "Urgent Portal Deadline (" + opp.getSourceAgency() + "): " + opp.getTitle() + " — " + timing + ".";
                createAlertIfAbsent(user, opp, "URGENT_CLOSING", msg, daysLeft, key);
            } else if (pref.getNotifyOnNewSync() && Boolean.TRUE.equals(opp.getNewlySynced()) && opp.getStatus() != OpportunityStatus.EXPIRED) {
                // Highlight newly discovered live opportunities (limit alert flood via unique key)
                String key = "SYNC-" + user + "-" + opp.getId() + "-" + today;
                String windowInfo = Boolean.TRUE.equals(opp.getDeadlineUndisclosed())
                        ? "Window Open (Closing Date TBA / Rolling)"
                        : "Closing on " + opp.getDeadline();
                String msg = "Live Sync Alert (" + opp.getSourceAgency() + "): " + opp.getTitle() + " — " + windowInfo + ".";
                createAlertIfAbsent(user, opp, "NEW_SYNC_ALERT", msg, daysLeft, key);
            }
        }

        return alertRepository.findByUserIdentifierOrderByCreatedAtDesc(user);
    }

    private void createAlertIfAbsent(String user, Opportunity opp, String type, String message, Long daysRemaining, String uniqueKey) {
        if (alertRepository.findByUniqueAlertKey(uniqueKey).isPresent()) return;
        NotificationAlert alert = new NotificationAlert();
        alert.setUserIdentifier(user);
        alert.setOpportunityId(opp.getId());
        alert.setOpportunityTitle(opp.getTitle());
        alert.setSourceAgency(opp.getSourceAgency());
        alert.setAlertType(type);
        alert.setMessage(message.length() > 590 ? message.substring(0, 587) + "..." : message);
        alert.setDaysRemaining(daysRemaining);
        alert.setIsRead(false);
        alert.setUniqueAlertKey(uniqueKey);
        alertRepository.save(alert);
    }

    public Map<String, Object> getNotificationsPayload(String userIdentifier) {
        String user = normalizeUser(userIdentifier);
        List<NotificationAlert> alerts = alertRepository.findByUserIdentifierOrderByCreatedAtDesc(user);
        if (alerts.isEmpty()) {
            alerts = generateAlertsForUser(user);
        }
        long unreadCount = alertRepository.countByUserIdentifierAndIsReadFalse(user);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("unreadCount", unreadCount);
        res.put("alerts", alerts.stream().limit(40).toList());
        return res;
    }

    @Transactional
    public void markAsRead(Long alertId) {
        alertRepository.findById(alertId).ifPresent(a -> {
            a.setIsRead(true);
            alertRepository.save(a);
        });
    }

    @Transactional
    public void markAllRead(String userIdentifier) {
        String user = normalizeUser(userIdentifier);
        List<NotificationAlert> list = alertRepository.findByUserIdentifierOrderByCreatedAtDesc(user);
        list.forEach(a -> a.setIsRead(true));
        alertRepository.saveAll(list);
    }

    public Map<String, Object> buildDigestPreview(String userIdentifier) {
        String user = normalizeUser(userIdentifier);
        ReminderPreference pref = getOrCreatePreference(user);
        List<ApplicationBookmark> bookmarks = bookmarkRepository.findByUserIdentifierOrderByCreatedAtDesc(user);
        LocalDate today = LocalDate.now();

        List<Map<String, Object>> trackedReminders = new ArrayList<>();
        for (ApplicationBookmark bm : bookmarks) {
            Opportunity opp = bm.getOpportunity();
            if (opp == null) continue;
            long daysLeft = opp.getDeadlineUndisclosed() ? 999L : ChronoUnit.DAYS.between(today, opp.getDeadline());
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("title", opp.getTitle());
            row.put("agency", opp.getSourceAgency());
            row.put("stage", bm.getStatus());
            row.put("deadline", Boolean.TRUE.equals(opp.getDeadlineUndisclosed()) ? "Window Open (TBA)" : opp.getDeadline().toString());
            row.put("daysRemaining", daysLeft);
            row.put("directApplyUrl", opp.getDirectApplyUrl() != null ? opp.getDirectApplyUrl() : opp.getOfficialUrl());
            trackedReminders.add(row);
        }

        List<Opportunity> closingSoonOpps = opportunityRepository.findAll().stream()
                .peek(Opportunity::refreshStatus)
                .filter(o -> !Boolean.TRUE.equals(o.getDeadlineUndisclosed()) && o.getDeadline() != null)
                .filter(o -> {
                    long d = ChronoUnit.DAYS.between(today, o.getDeadline());
                    return d >= 0 && d <= Math.max(pref.getReminderDaysBefore(), 10);
                })
                .sorted(Comparator.comparing(Opportunity::getDeadline))
                .limit(10)
                .toList();

        List<Map<String, Object>> urgentItems = new ArrayList<>();
        for (Opportunity o : closingSoonOpps) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("id", o.getId());
            row.put("title", o.getTitle());
            row.put("agency", o.getSourceAgency());
            row.put("deadline", o.getDeadline().toString());
            row.put("daysRemaining", ChronoUnit.DAYS.between(today, o.getDeadline()));
            row.put("directApplyUrl", o.getDirectApplyUrl() != null ? o.getDirectApplyUrl() : o.getOfficialUrl());
            urgentItems.add(row);
        }

        Map<String, Object> digest = new LinkedHashMap<>();
        digest.put("recipientEmail", pref.getEmailAddress());
        digest.put("generatedAt", LocalDate.now().toString());
        digest.put("reminderWindowDays", pref.getReminderDaysBefore());
        digest.put("trackedCount", trackedReminders.size());
        digest.put("urgentClosingCount", urgentItems.size());
        digest.put("trackedReminders", trackedReminders);
        digest.put("urgentOpportunities", urgentItems);
        return digest;
    }

    private void dispatchScheduledEmailIfDue(String userIdentifier) {
        ReminderPreference pref = getOrCreatePreference(userIdentifier);
        if (!Boolean.TRUE.equals(pref.getEmailDigestEnabled()) || !emailNotificationService.isConfigured()) {
            return;
        }
        LocalDate today = LocalDate.now();
        List<NotificationAlert> allAlerts = alertRepository.findByUserIdentifierOrderByCreatedAtDesc(pref.getUserIdentifier());
        boolean hasUnsentUrgent = allAlerts.stream()
                .anyMatch(a -> !Boolean.TRUE.equals(a.getEmailSent())
                        && ("URGENT_CLOSING".equals(a.getAlertType()) || "DEADLINE_REMINDER".equals(a.getAlertType())));
        boolean dailyDue = pref.getLastEmailSentDate() == null || pref.getLastEmailSentDate().isBefore(today);

        if (hasUnsentUrgent || dailyDue) {
            sendDigestEmailNow(pref.getUserIdentifier(), null);
        }
    }

    @Transactional
    public Map<String, Object> sendDigestEmailNow(String userIdentifier, String overrideRecipient) {
        String user = normalizeUser(userIdentifier);
        ReminderPreference pref = getOrCreatePreference(user);
        if (overrideRecipient != null && !overrideRecipient.isBlank() && overrideRecipient.contains("@")) {
            pref.setEmailAddress(overrideRecipient.trim());
            pref = prefRepository.save(pref);
        }

        generateAlertsForUser(user);
        Map<String, Object> digest = buildDigestPreview(user);
        Map<String, Object> result = emailNotificationService.sendDigestHtmlEmail(pref.getEmailAddress(), digest);
        result.put("trackedCount", digest.get("trackedCount"));
        result.put("urgentClosingCount", digest.get("urgentClosingCount"));

        if (Boolean.TRUE.equals(result.get("sent"))) {
            pref.setLastEmailSentDate(LocalDate.now());
            prefRepository.save(pref);
            List<NotificationAlert> alerts = alertRepository.findByUserIdentifierOrderByCreatedAtDesc(user);
            alerts.stream().filter(a -> !Boolean.TRUE.equals(a.getEmailSent())).forEach(a -> a.setEmailSent(true));
            alertRepository.saveAll(alerts);
        }
        return result;
    }

    public Map<String, Object> getEmailStatus() {
        return emailNotificationService.getStatus();
    }

    public Map<String, Object> configureRuntimeSmtp(String host, Integer port, String username, String password) {
        emailNotificationService.configureRuntimeSmtp(host, port, username, password);
        return emailNotificationService.getStatus();
    }

    private String normalizeUser(String userIdentifier) {
        return (userIdentifier == null || userIdentifier.trim().isEmpty()) ? DEFAULT_USER : userIdentifier.trim();
    }
}
