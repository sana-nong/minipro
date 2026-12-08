package com.sit.govopp.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.LocalDateTime;

@Entity
@Table(name = "reminder_preferences")
public class ReminderPreference {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true, length = 120)
    private String userIdentifier = "student@sit.ac.in";

    private Integer reminderDaysBefore = 7;
    private Integer urgentThresholdDays = 3;
    private Boolean notifyOnNewSync = true;
    private Boolean notifyOnProfileMatch = true;
    private Boolean emailDigestEnabled = true;

    @Column(length = 150)
    private String emailAddress = "student@sit.ac.in";

    @Column(length = 150)
    private String preferredQualification = "B.Tech / B.E";

    @Column(length = 250)
    private String preferredKeywords = "Engineering, Computer Science, Electronics, Research";

    private LocalDate lastEmailSentDate;
    private LocalDateTime updatedAt;

    public ReminderPreference() {}

    @PrePersist
    @PreUpdate
    public void touch() {
        this.updatedAt = LocalDateTime.now();
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getUserIdentifier() { return userIdentifier; }
    public void setUserIdentifier(String userIdentifier) { this.userIdentifier = userIdentifier; }

    public Integer getReminderDaysBefore() { return reminderDaysBefore != null ? reminderDaysBefore : 7; }
    public void setReminderDaysBefore(Integer reminderDaysBefore) { this.reminderDaysBefore = reminderDaysBefore; }

    public Integer getUrgentThresholdDays() { return urgentThresholdDays != null ? urgentThresholdDays : 3; }
    public void setUrgentThresholdDays(Integer urgentThresholdDays) { this.urgentThresholdDays = urgentThresholdDays; }

    public Boolean getNotifyOnNewSync() { return Boolean.TRUE.equals(notifyOnNewSync); }
    public void setNotifyOnNewSync(Boolean notifyOnNewSync) { this.notifyOnNewSync = notifyOnNewSync; }

    public Boolean getNotifyOnProfileMatch() { return Boolean.TRUE.equals(notifyOnProfileMatch); }
    public void setNotifyOnProfileMatch(Boolean notifyOnProfileMatch) { this.notifyOnProfileMatch = notifyOnProfileMatch; }

    public Boolean getEmailDigestEnabled() { return Boolean.TRUE.equals(emailDigestEnabled); }
    public void setEmailDigestEnabled(Boolean emailDigestEnabled) { this.emailDigestEnabled = emailDigestEnabled; }

    public String getEmailAddress() { return emailAddress; }
    public void setEmailAddress(String emailAddress) { this.emailAddress = emailAddress; }

    public String getPreferredQualification() { return preferredQualification; }
    public void setPreferredQualification(String preferredQualification) { this.preferredQualification = preferredQualification; }

    public String getPreferredKeywords() { return preferredKeywords; }
    public void setPreferredKeywords(String preferredKeywords) { this.preferredKeywords = preferredKeywords; }

    public LocalDate getLastEmailSentDate() { return lastEmailSentDate; }
    public void setLastEmailSentDate(LocalDate lastEmailSentDate) { this.lastEmailSentDate = lastEmailSentDate; }

    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
