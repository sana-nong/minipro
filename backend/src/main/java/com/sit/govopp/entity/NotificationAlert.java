package com.sit.govopp.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "notification_alerts", indexes = {
    @Index(name = "idx_notif_user", columnList = "userIdentifier"),
    @Index(name = "idx_notif_key", columnList = "uniqueAlertKey")
})
public class NotificationAlert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String userIdentifier = "student@sit.ac.in";

    private Long opportunityId;

    @Column(nullable = false, length = 500)
    private String opportunityTitle;

    @Column(length = 100)
    private String sourceAgency;

    @Column(nullable = false, length = 50)
    private String alertType; // DEADLINE_REMINDER, URGENT_CLOSING, NEW_SYNC_ALERT, PROFILE_MATCH

    @Column(nullable = false, length = 600)
    private String message;

    private Long daysRemaining;

    @Column(nullable = false)
    private Boolean isRead = false;

    @Column(nullable = false)
    private Boolean emailSent = false;

    @Column(unique = true, length = 255)
    private String uniqueAlertKey;

    private LocalDateTime createdAt;

    public NotificationAlert() {}

    @PrePersist
    public void prePersist() {
        if (this.createdAt == null) this.createdAt = LocalDateTime.now();
        if (this.isRead == null) this.isRead = false;
        if (this.emailSent == null) this.emailSent = false;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }

    public String getUserIdentifier() { return userIdentifier; }
    public void setUserIdentifier(String userIdentifier) { this.userIdentifier = userIdentifier; }

    public Long getOpportunityId() { return opportunityId; }
    public void setOpportunityId(Long opportunityId) { this.opportunityId = opportunityId; }

    public String getOpportunityTitle() { return opportunityTitle; }
    public void setOpportunityTitle(String opportunityTitle) { this.opportunityTitle = opportunityTitle; }

    public String getSourceAgency() { return sourceAgency; }
    public void setSourceAgency(String sourceAgency) { this.sourceAgency = sourceAgency; }

    public String getAlertType() { return alertType; }
    public void setAlertType(String alertType) { this.alertType = alertType; }

    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }

    public Long getDaysRemaining() { return daysRemaining; }
    public void setDaysRemaining(Long daysRemaining) { this.daysRemaining = daysRemaining; }

    public Boolean getIsRead() { return Boolean.TRUE.equals(isRead); }
    public void setIsRead(Boolean isRead) { this.isRead = isRead; }

    public Boolean getEmailSent() { return Boolean.TRUE.equals(emailSent); }
    public void setEmailSent(Boolean emailSent) { this.emailSent = emailSent != null ? emailSent : false; }

    public String getUniqueAlertKey() { return uniqueAlertKey; }
    public void setUniqueAlertKey(String uniqueAlertKey) { this.uniqueAlertKey = uniqueAlertKey; }

    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
}
