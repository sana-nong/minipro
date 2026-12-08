package com.sit.govopp.service;

import jakarta.mail.internet.MimeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.stereotype.Service;
import org.springframework.web.util.HtmlUtils;

import java.util.*;

/**
 * Dispatches real HTML notification & deadline digest emails over SMTP (e.g. Gmail App Password).
 * Supports both environment-variable configuration and live volatile runtime configuration.
 */
@Service
public class EmailNotificationService {

    private static final Logger log = LoggerFactory.getLogger(EmailNotificationService.class);

    private final ObjectProvider<JavaMailSender> defaultMailSenderProvider;

    @Value("${spring.mail.host:smtp.gmail.com}")
    private String defaultHost;

    @Value("${spring.mail.port:587}")
    private int defaultPort;

    @Value("${spring.mail.username:}")
    private String defaultUsername;

    @Value("${spring.mail.password:}")
    private String defaultPassword;

    @Value("${app.mail.from:}")
    private String defaultFrom;

    // Optional runtime volatile SMTP config (never written to disk or logs)
    private volatile String runtimeHost;
    private volatile int runtimePort = 587;
    private volatile String runtimeUsername;
    private volatile String runtimePassword;

    public EmailNotificationService(ObjectProvider<JavaMailSender> defaultMailSenderProvider) {
        this.defaultMailSenderProvider = defaultMailSenderProvider;
    }

    public boolean isConfigured() {
        if (runtimeUsername != null && !runtimeUsername.isBlank()
                && runtimePassword != null && !runtimePassword.isBlank()) {
            return true;
        }
        return defaultUsername != null && !defaultUsername.isBlank()
                && defaultPassword != null && !defaultPassword.isBlank()
                && defaultMailSenderProvider.getIfAvailable() != null;
    }

    public synchronized void configureRuntimeSmtp(String host, Integer port, String username, String password) {
        if (username == null || username.isBlank() || password == null || password.isBlank()) {
            throw new IllegalArgumentException("SMTP username and App Password are required.");
        }
        this.runtimeHost = (host != null && !host.isBlank()) ? host.trim() : "smtp.gmail.com";
        this.runtimePort = (port != null && port > 0) ? port : 587;
        this.runtimeUsername = username.trim();
        // Strip spaces commonly present in 16-char Google App Passwords ("abcd efgh ijkl mnop")
        this.runtimePassword = password.replaceAll("\\s+", "");
        log.info("Configured runtime SMTP sender {} via {}:{}", this.runtimeUsername, this.runtimeHost, this.runtimePort);
    }

    public Map<String, Object> getStatus() {
        Map<String, Object> status = new LinkedHashMap<>();
        boolean usingRuntime = runtimeUsername != null && !runtimeUsername.isBlank()
                && runtimePassword != null && !runtimePassword.isBlank();
        String activeSender = usingRuntime ? runtimeUsername : defaultUsername;
        String activeHost = usingRuntime ? runtimeHost : defaultHost;
        int activePort = usingRuntime ? runtimePort : defaultPort;

        status.put("configured", isConfigured());
        status.put("host", activeHost);
        status.put("port", activePort);
        status.put("senderEmail", (activeSender != null && !activeSender.isBlank()) ? activeSender : "");
        return status;
    }

    public Map<String, Object> sendDigestHtmlEmail(String recipientEmail, Map<String, Object> digestPayload) {
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("recipient", recipientEmail);
        response.put("configured", isConfigured());

        if (recipientEmail == null || !recipientEmail.contains("@")) {
            response.put("sent", false);
            response.put("message", "Invalid recipient email address.");
            return response;
        }
        if (!isConfigured()) {
            response.put("sent", false);
            response.put("message", "SMTP is not configured yet. Enter a Gmail address & 16-character Google App Password (or set MAIL_USERNAME & MAIL_PASSWORD env vars) to send live emails.");
            return response;
        }

        try {
            JavaMailSender sender = resolveActiveSender();
            String fromAddress = resolveFromAddress();

            MimeMessage mimeMessage = sender.createMimeMessage();
            MimeMessageHelper helper = new MimeMessageHelper(mimeMessage, true, "UTF-8");
            helper.setFrom(fromAddress);
            helper.setTo(recipientEmail.trim());
            helper.setSubject(buildSubject(digestPayload));
            helper.setText(buildHtmlBody(digestPayload), true);

            sender.send(mimeMessage);
            log.info("Successfully dispatched notification digest email to {}", recipientEmail);

            response.put("sent", true);
            response.put("senderEmail", fromAddress);
            response.put("message", "Email digest sent successfully to " + recipientEmail.trim() + "!");
            return response;
        } catch (Exception e) {
            log.warn("SMTP email dispatch failed for {}: {}", recipientEmail, e.getMessage());
            response.put("sent", false);
            response.put("message", "SMTP dispatch failed: " + e.getMessage());
            return response;
        }
    }

    private JavaMailSender resolveActiveSender() {
        if (runtimeUsername != null && !runtimeUsername.isBlank()
                && runtimePassword != null && !runtimePassword.isBlank()) {
            JavaMailSenderImpl impl = new JavaMailSenderImpl();
            impl.setHost(runtimeHost != null ? runtimeHost : "smtp.gmail.com");
            impl.setPort(runtimePort > 0 ? runtimePort : 587);
            impl.setUsername(runtimeUsername);
            impl.setPassword(runtimePassword);
            Properties props = impl.getJavaMailProperties();
            props.put("mail.transport.protocol", "smtp");
            props.put("mail.smtp.auth", "true");
            props.put("mail.smtp.starttls.enable", "true");
            props.put("mail.smtp.connectiontimeout", "8000");
            props.put("mail.smtp.timeout", "8000");
            return impl;
        }
        JavaMailSender defaultSender = defaultMailSenderProvider.getIfAvailable();
        if (defaultSender == null) {
            throw new IllegalStateException("No JavaMailSender bean available.");
        }
        return defaultSender;
    }

    private String resolveFromAddress() {
        if (runtimeUsername != null && !runtimeUsername.isBlank()) {
            return runtimeUsername;
        }
        if (defaultFrom != null && !defaultFrom.isBlank()) {
            return defaultFrom;
        }
        return defaultUsername;
    }

    private String buildSubject(Map<String, Object> digest) {
        Object urgentCount = digest.getOrDefault("urgentClosingCount", 0);
        Object trackedCount = digest.getOrDefault("trackedCount", 0);
        return "[GovOpportunity Alert] " + urgentCount + " Urgent Deadlines | " + trackedCount + " Tracked Applications (" + digest.get("generatedAt") + ")";
    }

    @SuppressWarnings("unchecked")
    private String buildHtmlBody(Map<String, Object> digest) {
        List<Map<String, Object>> tracked = (List<Map<String, Object>>) digest.getOrDefault("trackedReminders", List.of());
        List<Map<String, Object>> urgent = (List<Map<String, Object>>) digest.getOrDefault("urgentOpportunities", List.of());

        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><body style=\"font-family:Arial,sans-serif;background:#f8fafc;padding:20px;color:#0f172a;\">");
        html.append("<div style=\"max-width:680px;margin:0 auto;background:#ffffff;border:1px solid #cbd5e1;border-radius:10px;overflow:hidden;\">");
        html.append("<div style=\"background:#1e3a8a;color:#ffffff;padding:18px 24px;\">");
        html.append("<h2 style=\"margin:0;font-size:18px;\">GovOpportunity Monitor — Official Opportunity Alert</h2>");
        html.append("<p style=\"margin:4px 0 0;font-size:13px;color:#bfdbfe;\">Automated Deadline &amp; Portal Sync Digest &bull; ")
            .append(HtmlUtils.htmlEscape(String.valueOf(digest.get("generatedAt")))).append("</p>");
        html.append("</div><div style=\"padding:20px 24px;\">");

        if (!tracked.isEmpty()) {
            html.append("<h3 style=\"font-size:15px;color:#1e3a8a;margin-top:0;\">Your Tracked Application Reminders (").append(tracked.size()).append(")</h3>");
            html.append("<ul style=\"padding-left:18px;\">");
            for (Map<String, Object> row : tracked) {
                html.append("<li style=\"margin-bottom:8px;font-size:13px;\"><strong>[")
                    .append(HtmlUtils.htmlEscape(String.valueOf(row.get("agency")))).append("]</strong> ")
                    .append(HtmlUtils.htmlEscape(String.valueOf(row.get("title"))))
                    .append(" — Stage: <em>").append(HtmlUtils.htmlEscape(String.valueOf(row.get("stage")))).append("</em>")
                    .append(" | Deadline: <strong>").append(HtmlUtils.htmlEscape(String.valueOf(row.get("deadline")))).append("</strong>");
                if (row.get("directApplyUrl") != null) {
                    html.append(" &bull; <a href=\"").append(HtmlUtils.htmlEscape(String.valueOf(row.get("directApplyUrl")))).append("\">Official Portal</a>");
                }
                html.append("</li>");
            }
            html.append("</ul>");
        }

        html.append("<h3 style=\"font-size:15px;color:#b91c1c;\">Urgent Opportunities Closing Soon (").append(urgent.size()).append(")</h3>");
        if (urgent.isEmpty()) {
            html.append("<p style=\"font-size:13px;color:#64748b;\">No urgent deadlines falling inside your current reminder threshold.</p>");
        } else {
            html.append("<table style=\"width:100%;border-collapse:collapse;font-size:13px;\">");
            html.append("<tr style=\"background:#fef2f2;text-align:left;\"><th style=\"padding:8px;border:1px solid #fecaca;\">Agency</th><th style=\"padding:8px;border:1px solid #fecaca;\">Opportunity</th><th style=\"padding:8px;border:1px solid #fecaca;\">Deadline</th></tr>");
            for (Map<String, Object> u : urgent) {
                html.append("<tr>");
                html.append("<td style=\"padding:8px;border:1px solid #e2e8f0;font-weight:bold;\">")
                    .append(HtmlUtils.htmlEscape(String.valueOf(u.get("agency")))).append("</td>");
                html.append("<td style=\"padding:8px;border:1px solid #e2e8f0;\">");
                if (u.get("directApplyUrl") != null) {
                    html.append("<a href=\"").append(HtmlUtils.htmlEscape(String.valueOf(u.get("directApplyUrl")))).append("\" style=\"color:#1d4ed8;text-decoration:none;font-weight:bold;\">")
                        .append(HtmlUtils.htmlEscape(String.valueOf(u.get("title")))).append("</a>");
                } else {
                    html.append(HtmlUtils.htmlEscape(String.valueOf(u.get("title"))));
                }
                html.append("</td>");
                html.append("<td style=\"padding:8px;border:1px solid #e2e8f0;color:#b91c1c;white-space:nowrap;\">")
                    .append(HtmlUtils.htmlEscape(String.valueOf(u.get("deadline"))))
                    .append(" (").append(HtmlUtils.htmlEscape(String.valueOf(u.get("daysRemaining")))).append("d left)</td>");
                html.append("</tr>");
            }
            html.append("</table>");
        }

        html.append("<p style=\"margin-top:20px;font-size:12px;color:#64748b;\">Always verify eligibility and final dates directly on the linked official portal / PDF.</p>");
        html.append("</div></div></body></html>");
        return html.toString();
    }
}
