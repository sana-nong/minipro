package com.sit.govopp.controller;

import com.sit.govopp.entity.NotificationAlert;
import com.sit.govopp.entity.ReminderPreference;
import com.sit.govopp.service.NotificationService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/notifications")
public class NotificationController {

    private final NotificationService notificationService;

    public NotificationController(NotificationService notificationService) {
        this.notificationService = notificationService;
    }

    @GetMapping
    public ResponseEntity<Map<String, Object>> getNotifications(
            @RequestParam(defaultValue = "student@sit.ac.in") String userIdentifier) {
        return ResponseEntity.ok(notificationService.getNotificationsPayload(userIdentifier));
    }

    @PostMapping("/refresh")
    public ResponseEntity<Map<String, Object>> refreshNotifications(
            @RequestParam(defaultValue = "student@sit.ac.in") String userIdentifier) {
        notificationService.generateAlertsForUser(userIdentifier);
        return ResponseEntity.ok(notificationService.getNotificationsPayload(userIdentifier));
    }

    @PostMapping("/mark-read/{id}")
    public ResponseEntity<Void> markRead(@PathVariable Long id) {
        notificationService.markAsRead(id);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/mark-all-read")
    public ResponseEntity<Void> markAllRead(
            @RequestParam(defaultValue = "student@sit.ac.in") String userIdentifier) {
        notificationService.markAllRead(userIdentifier);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/preferences")
    public ResponseEntity<ReminderPreference> getPreferences(
            @RequestParam(defaultValue = "student@sit.ac.in") String userIdentifier) {
        return ResponseEntity.ok(notificationService.getOrCreatePreference(userIdentifier));
    }

    @PutMapping("/preferences")
    public ResponseEntity<ReminderPreference> updatePreferences(
            @RequestParam(defaultValue = "student@sit.ac.in") String userIdentifier,
            @RequestBody ReminderPreference preference) {
        return ResponseEntity.ok(notificationService.updatePreference(userIdentifier, preference));
    }

    @GetMapping("/digest-preview")
    public ResponseEntity<Map<String, Object>> getDigestPreview(
            @RequestParam(defaultValue = "student@sit.ac.in") String userIdentifier) {
        return ResponseEntity.ok(notificationService.buildDigestPreview(userIdentifier));
    }
}
