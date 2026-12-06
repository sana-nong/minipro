package com.sit.govopp.entity;

import jakarta.persistence.*;
import java.time.LocalDateTime;

@Entity
@Table(name = "application_bookmarks")
public class ApplicationBookmark {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.EAGER)
    @JoinColumn(name = "opportunity_id", nullable = false)
    private Opportunity opportunity;

    private String userIdentifier; // e.g. "student@sit.ac.in" or default demo user

    @Column(nullable = false, length = 50)
    private String status; // BOOKMARKED, APPLIED, INTERVIEW_SCHEDULED, COMPLETED

    @Column(length = 1000)
    private String notes;

    private Integer customReminderDays = 7;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public ApplicationBookmark() {}

    public ApplicationBookmark(Opportunity opportunity, String userIdentifier, String status, String notes) {
        this.opportunity = opportunity;
        this.userIdentifier = userIdentifier;
        this.status = status;
        this.notes = notes;
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
    }

    @PrePersist
    public void prePersist() {
        this.createdAt = LocalDateTime.now();
        this.updatedAt = LocalDateTime.now();
        if (this.status == null) this.status = "BOOKMARKED";
    }

    @PreUpdate
    public void preUpdate() {
        this.updatedAt = LocalDateTime.now();
    }

    // Getters and Setters
    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public Opportunity getOpportunity() {
        return opportunity;
    }

    public void setOpportunity(Opportunity opportunity) {
        this.opportunity = opportunity;
    }

    public String getUserIdentifier() {
        return userIdentifier;
    }

    public void setUserIdentifier(String userIdentifier) {
        this.userIdentifier = userIdentifier;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public String getNotes() {
        return notes;
    }

    public void setNotes(String notes) {
        this.notes = notes;
    }

    public Integer getCustomReminderDays() {
        return customReminderDays != null ? customReminderDays : 7;
    }

    public void setCustomReminderDays(Integer customReminderDays) {
        this.customReminderDays = customReminderDays;
    }

    public LocalDateTime getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(LocalDateTime createdAt) {
        this.createdAt = createdAt;
    }

    public LocalDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(LocalDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
