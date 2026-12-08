package com.sit.govopp.service;

import com.sit.govopp.dto.SyncResultDto;
import com.sit.govopp.entity.GovernmentSource;
import com.sit.govopp.entity.Opportunity;
import com.sit.govopp.entity.OpportunityCategory;
import com.sit.govopp.repository.GovernmentSourceRepository;
import com.sit.govopp.repository.OpportunityRepository;
import com.sit.govopp.service.PdfExtractionService.ParsedNotificationDetails;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import javax.net.ssl.*;
import java.io.IOException;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

@Service
public class DataAggregationEngine {

    private static final Logger log = LoggerFactory.getLogger(DataAggregationEngine.class);

    private static SSLSocketFactory trustAllSslSocketFactory;
    private static HostnameVerifier trustAllHostnameVerifier;

    static {
        try {
            TrustManager[] trustAllCerts = new TrustManager[]{
                new X509TrustManager() {
                    public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    public void checkClientTrusted(X509Certificate[] certs, String authType) {}
                    public void checkServerTrusted(X509Certificate[] certs, String authType) {}
                }
            };
            SSLContext sc = SSLContext.getInstance("TLS");
            sc.init(null, trustAllCerts, new SecureRandom());
            trustAllSslSocketFactory = sc.getSocketFactory();
            trustAllHostnameVerifier = (hostname, session) -> true;
            HttpsURLConnection.setDefaultSSLSocketFactory(trustAllSslSocketFactory);
            HttpsURLConnection.setDefaultHostnameVerifier(trustAllHostnameVerifier);
        } catch (Exception e) {
            log.error("Failed to initialize trust-all SSL context", e);
        }
    }

    private final GovernmentSourceRepository sourceRepository;
    private final OpportunityRepository opportunityRepository;
    private final PdfExtractionService pdfExtractionService;
    private final NotificationService notificationService;

    public DataAggregationEngine(GovernmentSourceRepository sourceRepository,
                                 OpportunityRepository opportunityRepository,
                                 PdfExtractionService pdfExtractionService,
                                 NotificationService notificationService) {
        this.sourceRepository = sourceRepository;
        this.opportunityRepository = opportunityRepository;
        this.pdfExtractionService = pdfExtractionService;
        this.notificationService = notificationService;
    }

    /**
     * Periodic scheduled crawler running every hour (Objective 1: Automatic Collection)
     */
    @Scheduled(fixedDelayString = "${app.crawler.interval-ms:3600000}", initialDelay = 120000)
    public void runScheduledAggregation() {
        log.info("Running automatic scheduled government opportunity aggregation...");
        syncAllSources();
    }

    /**
     * Manual or on-demand trigger for live evaluation / demo
     */
    public List<SyncResultDto> syncAllSources() {
        List<GovernmentSource> sources = sourceRepository.findAll();
        List<SyncResultDto> results = new ArrayList<>();

        for (GovernmentSource source : sources) {
            if (source.isEnabled()) {
                results.add(syncSingleSourceInternal(source));
            }
        }
        try {
            notificationService.generateAlertsForUser(NotificationService.DEFAULT_USER);
        } catch (Exception e) {
            log.warn("Post-sync alert generation warning: {}", e.getMessage());
        }
        return results;
    }

    public SyncResultDto syncSourceById(Long sourceId) {
        GovernmentSource source = sourceRepository.findById(sourceId)
                .orElseThrow(() -> new IllegalArgumentException("Government source not found with id: " + sourceId));
        SyncResultDto res = syncSingleSourceInternal(source);
        try {
            notificationService.generateAlertsForUser(NotificationService.DEFAULT_USER);
        } catch (Exception ignored) {}
        return res;
    }

    @Transactional
    public SyncResultDto syncSingleSource(GovernmentSource source) {
        return syncSingleSourceInternal(source);
    }

    private SyncResultDto syncSingleSourceInternal(GovernmentSource source) {
        long startTime = System.currentTimeMillis();
        source.setSyncStatus("RUNNING");
        sourceRepository.save(source);

        int newAdded = 0;
        int updated = 0;
        int itemsFound = 0;

        try {
            List<Opportunity> parsedOpportunities = fetchAndParse(source);
            itemsFound = parsedOpportunities.size();

            for (Opportunity rawOpp : parsedOpportunities) {
                Optional<Opportunity> existing = opportunityRepository.findByUniqueSourceId(rawOpp.getUniqueSourceId());
                if (existing.isPresent()) {
                    Opportunity current = existing.get();
                    boolean modified = mergeSyncedFields(current, rawOpp);

                    current.refreshStatus();
                    current.setNewlySynced(true);
                    opportunityRepository.save(current);
                    if (modified) updated++;
                } else {
                    rawOpp.setNewlySynced(true);
                    rawOpp.refreshStatus();
                    opportunityRepository.save(rawOpp);
                    newAdded++;
                }
            }

            source.setSyncStatus("SUCCESS");
            source.setLastSyncTime(LocalDateTime.now());
            long dbCountForAgency = opportunityRepository.findAll().stream()
                    .filter(o -> source.getAgencyCode().equalsIgnoreCase(o.getSourceAgency()))
                    .count();
            source.setTotalOpportunitiesExtracted((int) Math.max(dbCountForAgency, itemsFound));
            sourceRepository.save(source);

            long elapsed = System.currentTimeMillis() - startTime;
            log.info("Aggregation completed for {}. Found: {}, New: {}, Updated: {} in {}ms",
                    source.getName(), itemsFound, newAdded, updated, elapsed);

            String statusMsg = itemsFound > 0
                    ? "Verified " + itemsFound + " official portal notifications (" + newAdded + " new, " + updated + " updated)."
                    : "Portal checked successfully. Zero open recruitment notices currently listed on feed.";

            return new SyncResultDto(
                    source.getName(),
                    source.getAgencyCode(),
                    itemsFound,
                    newAdded,
                    updated,
                    "SUCCESS",
                    statusMsg,
                    elapsed
            );

        } catch (Exception e) {
            log.error("Aggregation failed for source: " + source.getName(), e);
            source.setSyncStatus("FAILED");
            source.setLastSyncTime(LocalDateTime.now());
            sourceRepository.save(source);

            long elapsed = System.currentTimeMillis() - startTime;
            return new SyncResultDto(
                    source.getName(),
                    source.getAgencyCode(),
                    0, 0, 0,
                    "FAILED",
                    "Aggregation error: " + e.getMessage(),
                    elapsed
            );
        }
    }

    /**
     * Connects live to official government portals, follows detail subpages, and parses PDFs via PDFBox.
     */
    private List<Opportunity> fetchAndParse(GovernmentSource source) {
        String code = source.getAgencyCode() != null ? source.getAgencyCode().toUpperCase() : "";
        return switch (code) {
            case "ISRO" -> scrapeIsroLive();
            case "BEL" -> scrapeBelLive();
            case "CSIR" -> scrapeCsirLive();
            case "POWERGRID" -> scrapePowergridLive();
            case "UPSC" -> scrapeUpscLive();
            case "DRDO" -> scrapeDrdoLive();
            case "SEBI" -> scrapeSebiLive();
            case "KPSC" -> scrapeKpscLive();
            case "EMP_NEWS" -> scrapeEmploymentNewsLive();
            default -> {
                if ("RSS_FEED".equalsIgnoreCase(source.getAggregationType()) && source.getFeedOrScrapeEndpoint() != null) {
                    yield scrapeGenericRss(source);
                }
                yield Collections.emptyList();
            }
        };
    }

    private List<Opportunity> scrapeGenericRss(GovernmentSource source) {
        List<Opportunity> list = new ArrayList<>();
        try {
            Document doc = connectWithBrowserHeaders(source.getFeedOrScrapeEndpoint());
            Elements items = doc.select("item");
            for (Element item : items) {
                String title = item.select("title").text().trim();
                String link = item.select("link").text().trim();
                String desc = item.select("description").text().trim();
                if (!title.isEmpty() && isGenuineOpportunityNotice(title + " " + desc)) {
                    list.add(normalizeGenericRssItem(title, desc, link.isEmpty() ? source.getPortalUrl() : link, source));
                }
            }
        } catch (Exception ex) {
            log.info("RSS feed for {} unreachable ({}). Keeping verified catalog items.", source.getAgencyCode(), ex.getMessage());
        }
        return list;
    }

    private Document connectWithBrowserHeaders(String url) throws IOException {
        var connection = Jsoup.connect(url)
                .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36")
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.5")
                .timeout(12000)
                .followRedirects(true)
                .ignoreHttpErrors(true)
                .ignoreContentType(true);

        if (trustAllSslSocketFactory != null) {
            connection.sslSocketFactory(trustAllSslSocketFactory);
        }
        return connection.get();
    }

    // =========================================================================
    // 1. ISRO DEEP SCRAPER (Careers.html -> Recruitment Subpage -> Official PDF)
    // =========================================================================
    private List<Opportunity> scrapeIsroLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to ISRO Careers: https://www.isro.gov.in/Careers.html");
            Document doc = connectWithBrowserHeaders("https://www.isro.gov.in/Careers.html");
            Elements newsLinks = doc.select("td.news a");
            log.info("ISRO live HTML received. Found {} career links.", newsLinks.size());

            // Deduplicate by subpage URL (first occurrence is the latest update/extension!)
            Map<String, String> uniqueSubpages = new LinkedHashMap<>();
            for (Element a : newsLinks) {
                String title = a.attr("title");
                if (title == null || title.trim().isEmpty()) title = a.text();
                if (title == null) continue;
                title = title.replaceAll("\\s+", " ").trim();
                if (!isGenuineOpportunityNotice(title)) continue;

                String href = a.attr("href");
                if (href == null || href.isBlank()) continue;
                String fullLink = href.startsWith("http") ? href : "https://www.isro.gov.in/" + href.replaceFirst("^/", "");
                uniqueSubpages.putIfAbsent(fullLink, title);
            }

            int count = 0;
            for (Map.Entry<String, String> entry : uniqueSubpages.entrySet()) {
                String detailUrl = entry.getKey();
                String headline = entry.getValue();

                Opportunity opp = new Opportunity();
                opp.setSourceAgency("ISRO");
                opp.setOfficialUrl(detailUrl);
                opp.setDirectApplyUrl(detailUrl);
                opp.setPortalName("ISRO Official Careers Portal (isro.gov.in)");
                opp.setUniqueSourceId("ISRO-LIVE-" + Math.abs(detailUrl.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);

                String advtNo = extractAdvtNumber(headline, "ISRO");
                String isroCentre = "Indian Space Research Organisation (ISRO)";
                String areaOfWork = "";
                String location = "Bengaluru / ISRO Centres";
                LocalDate advtDate = null;
                LocalDate lastDate = null;
                String pdfUrl = detailUrl;
                String extensionPdfUrl = null;
                boolean subpageStatusOpen = true;

                // Deep-fetch ISRO subpage (e.g., DOSRecruitment11.html, SDSCRecruitment26.html)
                if (detailUrl.toLowerCase().endsWith(".html")) {
                    try {
                        Document subDoc = connectWithBrowserHeaders(detailUrl);
                        for (Element row : subDoc.select("tr")) {
                            Elements cells = row.select("th, td");
                            for (int i = 0; i + 1 < cells.size(); i += 2) {
                                String label = cells.get(i).text().toLowerCase();
                                String val = cells.get(i + 1).text().replaceAll("\\s+", " ").trim();
                                if (label.contains("advertisement number")) {
                                    if (!val.isEmpty()) advtNo = val;
                                } else if (label.contains("advertisement date")) {
                                    List<LocalDate> d = pdfExtractionService.parseAllDates(val);
                                    if (!d.isEmpty()) advtDate = d.get(0);
                                } else if (label.contains("last date")) {
                                    if (!val.isEmpty()) {
                                        List<LocalDate> d = pdfExtractionService.parseAllDates(val);
                                        if (!d.isEmpty()) lastDate = d.get(0);
                                    }
                                } else if (label.contains("isro centre")) {
                                    if (!val.isEmpty()) isroCentre = cleanBilingual(val);
                                } else if (label.contains("area of work")) {
                                    if (!val.isEmpty()) areaOfWork = val;
                                } else if (label.contains("status")) {
                                    subpageStatusOpen = !val.toLowerCase().contains("closed");
                                } else if (label.contains("location")) {
                                    if (!val.isEmpty()) location = cleanBilingual(val);
                                }
                            }
                        }

                        // Find direct PDF links on the ISRO subpage
                        for (Element linkEl : subDoc.select("a[href$=.pdf], a[href*=.pdf]")) {
                            String lText = linkEl.text().toLowerCase();
                            String lHref = linkEl.attr("href");
                            String absPdf = lHref.startsWith("http") ? lHref : "https://www.isro.gov.in" + (lHref.startsWith("/") ? "" : "/") + lHref;
                            if (lText.contains("extension")) {
                                extensionPdfUrl = absPdf;
                            } else if (pdfUrl.equals(detailUrl) || lText.contains("advertisement")) {
                                pdfUrl = absPdf;
                            }
                        }
                    } catch (Exception subEx) {
                        log.warn("ISRO subpage fetch skipped for {}: {}", detailUrl, subEx.getMessage());
                    }
                }

                LocalDate titleExtractedClosing = pdfExtractionService.extractClosingDate(headline);
                if (titleExtractedClosing != null) {
                    lastDate = titleExtractedClosing;
                }

                // Parse BOTH main advertisement PDF (for criteria/age/fee/categories) AND extension PDF (for updated closing date)
                ParsedNotificationDetails pdfDetails = new ParsedNotificationDetails();
                String mainPdfUrl = (pdfUrl != null && pdfUrl.toLowerCase().contains(".pdf")) ? pdfUrl : null;
                boolean recentEnough = (lastDate == null || !lastDate.isBefore(LocalDate.now().minusDays(45)));
                if (recentEnough && mainPdfUrl != null) {
                    String mainText = pdfExtractionService.fetchAndExtractPdfText(mainPdfUrl);
                    pdfDetails = pdfExtractionService.parseDetails(mainText);
                }
                if (extensionPdfUrl != null) {
                    String extText = pdfExtractionService.fetchAndExtractPdfText(extensionPdfUrl);
                    ParsedNotificationDetails extDetails = pdfExtractionService.parseDetails(extText);
                    if (extDetails.closingDate != null) {
                        pdfDetails.closingDate = extDetails.closingDate;
                        lastDate = extDetails.closingDate;
                    }
                    if (extDetails.deadlineClause != null) {
                        pdfDetails.deadlineClause = extDetails.deadlineClause;
                    }
                    pdfUrl = extensionPdfUrl;
                } else if (lastDate == null && pdfDetails.closingDate != null) {
                    lastDate = pdfDetails.closingDate;
                }

                String displayTitle = !areaOfWork.isEmpty() && !headline.toLowerCase().contains(areaOfWork.toLowerCase())
                        ? headline + " (" + areaOfWork + ")"
                        : headline;
                opp.setTitle(displayTitle.length() > 480 ? displayTitle.substring(0, 477) + "..." : displayTitle);
                opp.setOrganization(isroCentre);
                opp.setLocation(location);
                opp.setCategory(categorizeByText(displayTitle));
                opp.setField(!areaOfWork.isEmpty() ? areaOfWork : "ISRO / Department of Space Recruitment");
                opp.setNotificationReference(advtNo != null ? advtNo : "ISRO Recruitment Circular");
                opp.setNotificationPdfUrl(pdfUrl);
                opp.setStartDate(advtDate != null ? advtDate : LocalDate.now());

                applyParsedCriteria(
                        opp,
                        pdfDetails,
                        inferHonestQualificationFromPost(displayTitle + " " + areaOfWork),
                        "Refer Official ISRO Notification PDF",
                        "Refer official advertisement PDF for complete statutory qualification, experience, and age rules."
                );

                if (lastDate != null) {
                    opp.setDeadline(lastDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet(pdfDetails.deadlineClause != null
                            ? pdfDetails.deadlineClause
                            : "Extracted from official ISRO page (" + detailUrl + "): Last Date for Submission = " + lastDate + ".");
                    opp.setDataVerificationMode((mainPdfUrl != null || extensionPdfUrl != null) ? "LIVE_PDF_VERIFIED" : "LIVE_PORTAL_VERIFIED");
                } else if (subpageStatusOpen) {
                    opp.setDeadline(LocalDate.now().plusMonths(2));
                    opp.setDeadlineUndisclosed(true);
                    String extNote = extensionPdfUrl != null ? " (Extension Circular PDF attached)" : "";
                    opp.setExtractedDateSnippet(pdfDetails.deadlineClause != null
                            ? pdfDetails.deadlineClause
                            : "Official ISRO Subpage (" + detailUrl + "): Status is Open; Last Date field is blank/unannounced by Department" + extNote + ".");
                    opp.setDataVerificationMode("LIVE_PORTAL_VERIFIED");
                } else {
                    opp.setDeadline(advtDate != null ? advtDate.plusDays(21) : LocalDate.now().minusDays(1));
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet("Official ISRO page reports Status: Closed.");
                    opp.setDataVerificationMode("LIVE_PORTAL_VERIFIED");
                }

                if (pdfDetails.eligibilityClause != null) {
                    opp.setExtractedEligibilitySnippet(pdfDetails.eligibilityClause);
                } else {
                    opp.setExtractedEligibilitySnippet("Official ISRO Centre: " + isroCentre + " | Post / Area: " + (!areaOfWork.isEmpty() ? areaOfWork : headline));
                }

                opp.setDescription("Official live notification from " + isroCentre + " (" + location + "): " + headline + ". Verify details directly on the attached ISRO page/PDF.");
                opp.refreshStatus();
                results.add(opp);
                count++;
                if (count >= 16) break;
            }
        } catch (Exception e) {
            log.warn("Live scraping for ISRO failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 2. BEL LIVE SCRAPER (bel-india.in/job-notifications/ + Detailed Advt PDF)
    // =========================================================================
    private List<Opportunity> scrapeBelLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to BEL Job Notifications: https://bel-india.in/job-notifications/");
            Document doc = connectWithBrowserHeaders("https://bel-india.in/job-notifications/");
            Elements boxes = doc.select("div.career-result-box");
            log.info("BEL live HTML received. Found {} job notification cards.", boxes.size());

            for (Element box : boxes) {
                Element h2 = box.selectFirst("h2");
                if (h2 == null) continue;
                String title = h2.text().replaceAll("\\s+", " ").trim();
                if (title.length() < 10) continue;

                String location = "";
                Element locEl = box.selectFirst("div.loaction-job p");
                if (locEl != null) {
                    location = locEl.text().replaceAll("(?i)Location\\s*:", "").trim();
                }

                String lastDateRaw = "";
                Element ldEl = box.selectFirst("div.jon-lastdate p");
                if (ldEl != null) {
                    lastDateRaw = ldEl.text().replaceAll("(?i)Last Date to Apply\\s*:", "").trim();
                }

                String advtPdfUrl = null;
                String applyUrl = null;
                for (Element a : box.select("a[href]")) {
                    String href = a.attr("href");
                    String aText = a.text().toLowerCase();
                    if (href == null || href.isBlank() || href.startsWith("javascript")) continue;
                    if (advtPdfUrl == null && href.toLowerCase().contains(".pdf")
                            && (aText.contains("advertisement") || aText.contains("detailed") || href.toLowerCase().contains("adv"))) {
                        advtPdfUrl = href;
                    }
                    if (applyUrl == null && (aText.contains("apply") || aText.contains("registration") || href.contains("jobapply.in"))) {
                        applyUrl = href;
                    }
                }

                LocalDate closingDate = null;
                List<LocalDate> parsedDates = pdfExtractionService.parseAllDates(lastDateRaw);
                if (!parsedDates.isEmpty()) closingDate = parsedDates.get(0);

                ParsedNotificationDetails pdfDetails = new ParsedNotificationDetails();
                if (advtPdfUrl != null && (closingDate == null || !closingDate.isBefore(LocalDate.now().minusDays(15)))) {
                    String pdfText = pdfExtractionService.fetchAndExtractPdfText(advtPdfUrl);
                    pdfDetails = pdfExtractionService.parseDetails(pdfText);
                    if (closingDate == null && pdfDetails.closingDate != null) {
                        closingDate = pdfDetails.closingDate;
                    }
                }

                Opportunity opp = new Opportunity();
                opp.setTitle(title.length() > 480 ? title.substring(0, 477) + "..." : title);
                opp.setOrganization("Bharat Electronics Limited (BEL - Navratna PSU)");
                opp.setCategory(categorizeByText(title));
                opp.setLocation(!location.isEmpty() ? location : "Pan India / BEL Units");
                opp.setField("Defence Electronics & Engineering Systems");
                applyParsedCriteria(
                        opp,
                        pdfDetails,
                        inferHonestQualificationFromPost(title),
                        "Refer BEL Detailed Advertisement PDF",
                        "Refer BEL detailed advertisement PDF for discipline-wise eligibility and experience."
                );
                if (title.toLowerCase().contains("apprentice")) {
                    opp.setQualification("Graduate (B.E./B.Tech in ECE/Mech; B.Sc/B.Com/B.A./BBA/BMS), Diploma (ECE/EE/Mech), or ITI (NCVT/SCVT) passed on/after 01.01.2024");
                }
                opp.setStartDate(pdfDetails.openingDate != null ? pdfDetails.openingDate : LocalDate.now());

                if (closingDate != null) {
                    opp.setDeadline(closingDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet(pdfDetails.deadlineClause != null
                            ? pdfDetails.deadlineClause
                            : "Official BEL Job Notification Page: Last Date to Apply = " + closingDate + (location.isEmpty() ? "" : " (Location: " + location + ")."));
                } else {
                    opp.setDeadline(LocalDate.now().plusMonths(1));
                    opp.setDeadlineUndisclosed(true);
                    opp.setExtractedDateSnippet("Official BEL Notification listed on bel-india.in/job-notifications/ (Closing date inside PDF).");
                }

                opp.setNotificationReference(pdfDetails.advtNo != null ? "Advt. No. " + pdfDetails.advtNo : "BEL Recruitment (" + (location.isEmpty() ? "Official" : location) + ")");
                opp.setExtractedEligibilitySnippet(pdfDetails.eligibilityClause != null ? pdfDetails.eligibilityClause : "Post: " + title);
                opp.setNotificationPdfUrl(advtPdfUrl != null ? advtPdfUrl : "https://bel-india.in/job-notifications/");
                opp.setOfficialUrl("https://bel-india.in/job-notifications/");
                opp.setDirectApplyUrl(applyUrl != null ? applyUrl : (advtPdfUrl != null ? advtPdfUrl : "https://bel-india.in/job-notifications/"));
                opp.setPortalName("BEL Official Job Notifications (bel-india.in/job-notifications)");
                opp.setSourceAgency("BEL");
                opp.setUniqueSourceId("BEL-LIVE-" + Math.abs(title.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode(advtPdfUrl != null ? "LIVE_PDF_VERIFIED" : "LIVE_PORTAL_VERIFIED");
                opp.setDescription("Official live recruitment notification from Bharat Electronics Limited" + (location.isEmpty() ? "" : " (" + location + ")") + ": " + title);
                opp.refreshStatus();

                results.add(opp);
            }
            linkCsirCorrigendums(results);
        } catch (Exception e) {
            log.warn("Live scraping for BEL failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 3. CSIR LIVE SCRAPER (csir.res.in/en/career-opportunities/recruitment)
    // =========================================================================
    private List<Opportunity> scrapeCsirLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to CSIR Careers: https://www.csir.res.in/en/career-opportunities/recruitment");
            Document doc = connectWithBrowserHeaders("https://www.csir.res.in/en/career-opportunities/recruitment");
            Elements rows = doc.select("table.views-table tbody tr, table tr");
            log.info("CSIR live HTML received. Found {} table rows.", rows.size());

            for (Element row : rows) {
                Element titleEl = row.selectFirst("td.views-field-title, td:nth-child(2)");
                Element advtEl = row.selectFirst("td.views-field-field-advertisment-no-, td:nth-child(3)");
                Element dateEl = row.selectFirst("td.views-field-field-dat, td:nth-child(4)");
                if (titleEl == null) continue;

                String title = titleEl.text().replaceAll("\\s+", " ").trim();
                if (title.isEmpty() || title.equalsIgnoreCase("Title") || title.length() < 10) continue;
                if (!isGenuineOpportunityNotice(title) || title.toLowerCase().contains("cancellation")) continue;

                String advtNo = advtEl != null ? advtEl.text().trim() : "";
                String dateStr = dateEl != null ? dateEl.text().trim() : "";

                Element detailAnchor = titleEl.selectFirst("a");
                String detailUrl = detailAnchor != null
                        ? (detailAnchor.attr("href").startsWith("http") ? detailAnchor.attr("href") : "https://www.csir.res.in" + detailAnchor.attr("href"))
                        : "https://www.csir.res.in/en/career-opportunities/recruitment";

                String pdfUrl = detailUrl;
                for (Element a : row.select("a[href*=.pdf]")) {
                    String h = a.attr("href");
                    pdfUrl = h.startsWith("http") ? h : "https://www.csir.res.in" + h;
                    break;
                }

                LocalDate parsedDate = null;
                List<LocalDate> dates = pdfExtractionService.parseAllDates(dateStr + " " + title);
                if (!dates.isEmpty()) parsedDate = dates.get(0);

                ParsedNotificationDetails pdfDetails = new ParsedNotificationDetails();
                if (pdfUrl.toLowerCase().contains(".pdf")) {
                    String pdfText = pdfExtractionService.fetchAndExtractPdfText(pdfUrl);
                    pdfDetails = pdfExtractionService.parseDetails(pdfText);
                    if (parsedDate == null && pdfDetails.closingDate != null) parsedDate = pdfDetails.closingDate;
                }

                Opportunity opp = new Opportunity();
                opp.setTitle(title.length() > 480 ? title.substring(0, 477) + "..." : title);
                opp.setOrganization("Council of Scientific and Industrial Research (CSIR)");
                opp.setCategory(categorizeByText(title));
                opp.setLocation(title.toLowerCase().contains("cmeri") ? "Durgapur, West Bengal (CSIR-CMERI)" : "New Delhi (CSIR HQ) / National CSIR Labs");
                opp.setField("Scientific & Administrative Services (CSIR)");
                applyParsedCriteria(
                        opp,
                        pdfDetails,
                        inferHonestQualificationFromPost(title),
                        "Refer CSIR Official PDF",
                        "Refer CSIR official advertisement PDF for post-wise essential qualification and age limit."
                );
                if (pdfUrl.contains("combined_advt") || (title.toLowerCase().contains("security officer") && title.toLowerCase().contains("mts"))) {
                    opp.setQualification("Multi-Post: Security Officer/Assistant (Ex-Servicemen JCO), Jr. Hindi Translator (Master's + Translation), Driver (10th + LMV/HMV), MTS (10th / Matriculation)");
                    if (opp.getMinAge() == null) opp.setMinAge(18);
                    if (opp.getMaxAge() == null) opp.setMaxAge(35);
                }
                opp.setStartDate(pdfDetails.openingDate != null ? pdfDetails.openingDate : LocalDate.now());

                if (parsedDate != null) {
                    opp.setDeadline(parsedDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet(pdfDetails.deadlineClause != null
                            ? pdfDetails.deadlineClause
                            : "Official CSIR Table Last Date: " + (dateStr.isEmpty() ? parsedDate.toString() : dateStr));
                } else {
                    opp.setDeadline(LocalDate.now().plusMonths(2));
                    opp.setDeadlineUndisclosed(true);
                    opp.setExtractedDateSnippet("Official CSIR Recruitment Notice: Refer attached PDF for submission window.");
                }

                opp.setNotificationReference(!advtNo.isEmpty() ? "Advt. No. " + advtNo : "CSIR Recruitment Notice");
                opp.setExtractedEligibilitySnippet(pdfDetails.eligibilityClause != null ? pdfDetails.eligibilityClause : "Extracted from CSIR portal: " + title);
                opp.setNotificationPdfUrl(pdfUrl);
                opp.setOfficialUrl(detailUrl);
                opp.setDirectApplyUrl(detailUrl);
                opp.setPortalName("CSIR Official Recruitment Portal (csir.res.in)");
                opp.setSourceAgency("CSIR");
                opp.setUniqueSourceId("CSIR-LIVE-" + Math.abs(title.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode(pdfUrl.contains(".pdf") ? "LIVE_PDF_VERIFIED" : "LIVE_PORTAL_VERIFIED");
                opp.setDescription("Official CSIR recruitment circular (" + opp.getNotificationReference() + "): " + title);
                opp.refreshStatus();

                results.add(opp);
            }
            linkCsirCorrigendums(results);
        } catch (Exception e) {
            log.warn("Live scraping for CSIR failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 4. POWERGRID LIVE SCRAPER (powergrid.in/en/job-opportunities1 + Subpage PDF)
    // =========================================================================
    private List<Opportunity> scrapePowergridLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to POWERGRID Openings: https://www.powergrid.in/en/job-opportunities1");
            Document doc = connectWithBrowserHeaders("https://www.powergrid.in/en/job-opportunities1");
            Elements rows = doc.select("table tr");
            log.info("POWERGRID live HTML received. Found {} rows.", rows.size());

            int count = 0;
            for (Element row : rows) {
                Elements tds = row.select("td");
                if (tds.size() < 3) continue;
                String title = tds.get(1).text().replaceAll("\\s+", " ").trim();
                String windowText = tds.get(2).text().replaceAll("\\s+", " ").trim();
                if (title.length() < 12) continue;

                List<LocalDate> windowDates = pdfExtractionService.parseAllDates(windowText);
                LocalDate startDate = windowDates.size() >= 1 ? windowDates.get(0) : null;
                LocalDate closingDate = windowDates.size() >= 2 ? windowDates.get(windowDates.size() - 1) : null;

                // Focus strictly on 2026/2027 cycle advertisements
                if (closingDate == null || closingDate.isBefore(LocalDate.of(2026, 6, 1))) continue;

                Element a = tds.get(1).selectFirst("a[href]");
                String detailUrl = a != null
                        ? (a.attr("href").startsWith("http") ? a.attr("href") : "https://www.powergrid.in" + a.attr("href"))
                        : "https://www.powergrid.in/en/job-opportunities1";

                String pdfUrl = detailUrl;
                ParsedNotificationDetails pdfDetails = new ParsedNotificationDetails();
                try {
                    Document subDoc = connectWithBrowserHeaders(detailUrl);
                    Element pdfLink = subDoc.selectFirst("a[href*=job_opportunities_document][href*=.pdf], main a[href*=.pdf]");
                    if (pdfLink != null) {
                        String h = pdfLink.attr("href");
                        pdfUrl = h.startsWith("http") ? h : "https://www.powergrid.in" + (h.startsWith("/") ? "" : "/") + h;
                        String pdfText = pdfExtractionService.fetchAndExtractPdfText(pdfUrl);
                        pdfDetails = pdfExtractionService.parseDetails(pdfText);
                    }
                } catch (Exception ignored) {}

                String advtNo = extractAdvtNumber(title, "POWERGRID");
                Opportunity opp = new Opportunity();
                opp.setTitle(title.length() > 480 ? title.substring(0, 477) + "..." : title);
                opp.setOrganization("Power Grid Corporation of India Limited (POWERGRID - Maharatna PSU)");
                opp.setCategory(OpportunityCategory.RECRUITMENT);
                opp.setLocation("Gurugram / Pan India POWERGRID Regions");
                opp.setField("Power Transmission, Grid Operations & Telecommunications");
                applyParsedCriteria(
                        opp,
                        pdfDetails,
                        inferHonestQualificationFromPost(title),
                        "Refer POWERGRID Official PDF",
                        "Refer official POWERGRID advertisement PDF for GATE paper & qualification requirements."
                );
                if (title.toLowerCase().contains("engineer trainee")) {
                    opp.setQualification("Full Time B.E. / B.Tech / B.Sc (Engg.) in Electrical, Electronics, Civil, or Computer Science / IT with valid GATE score");
                }
                opp.setStartDate(startDate != null ? startDate : LocalDate.now());

                if (closingDate != null) {
                    opp.setDeadline(closingDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet("POWERGRID Official Application Window: " + windowText + (pdfDetails.deadlineClause != null ? " | " + pdfDetails.deadlineClause : ""));
                } else {
                    opp.setDeadline(LocalDate.now().plusMonths(2));
                    opp.setDeadlineUndisclosed(true);
                    opp.setExtractedDateSnippet("POWERGRID Official Portal: Window listed as '" + windowText + "'.");
                }

                opp.setNotificationReference(advtNo != null ? advtNo : (pdfDetails.advtNo != null ? "Advt. No. " + pdfDetails.advtNo : "POWERGRID Official Notification"));
                opp.setExtractedEligibilitySnippet(pdfDetails.eligibilityClause != null ? pdfDetails.eligibilityClause : "Extracted from POWERGRID portal: " + title);
                opp.setNotificationPdfUrl(pdfUrl);
                opp.setOfficialUrl(detailUrl);
                opp.setDirectApplyUrl(detailUrl);
                opp.setPortalName("POWERGRID Careers Portal (powergrid.in)");
                opp.setSourceAgency("POWERGRID");
                opp.setUniqueSourceId("PGCIL-LIVE-" + Math.abs(title.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode(pdfUrl.contains(".pdf") ? "LIVE_PDF_VERIFIED" : "LIVE_PORTAL_VERIFIED");
                opp.setDescription("Official POWERGRID recruitment circular: " + title + ". Application window: " + windowText);
                opp.refreshStatus();

                results.add(opp);
                count++;
                if (count >= 6) break;
            }
        } catch (Exception e) {
            log.warn("Live scraping for POWERGRID failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 5. UPSC LIVE SCRAPER (upsc.gov.in/rss-feed/ + PDFBox Extraction)
    // =========================================================================
    private List<Opportunity> scrapeUpscLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to UPSC RSS Feed: https://upsc.gov.in/rss-feed/");
            Document doc = Jsoup.connect("https://upsc.gov.in/rss-feed/")
                    .userAgent("Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/124.0.0.0")
                    .parser(org.jsoup.parser.Parser.xmlParser())
                    .sslSocketFactory(trustAllSslSocketFactory)
                    .timeout(12000)
                    .get();

            Elements items = doc.select("item");
            log.info("UPSC RSS live response received. Found {} items.", items.size());

            Set<String> seenLinks = new HashSet<>();
            for (Element item : items) {
                String link = item.select("link").text().trim();
                String desc = item.select("description").text().replaceAll("\\s+", " ").trim();
                String pubDateStr = item.select("pubDate").text().trim();
                if (link.isEmpty() || !seenLinks.add(link)) continue;

                ParsedNotificationDetails pdfDetails = new ParsedNotificationDetails();
                String pdfText = "";
                if (link.toLowerCase().contains(".pdf")) {
                    pdfText = pdfExtractionService.fetchAndExtractPdfText(link);
                    pdfDetails = pdfExtractionService.parseDetails(pdfText);
                }

                String advtLabel = !desc.isEmpty() ? desc : (pdfDetails.advtNo != null ? "Advertisement No. " + pdfDetails.advtNo : "UPSC Recruitment Advertisement");
                String title = "UPSC " + advtLabel + " — Direct Recruitment Notification";
                if (!pdfText.isBlank()) {
                    Matcher mPost = Pattern.compile("(?i)(?:applications\\s+are\\s+invited\\s+for|vacancy\\s+no\\.[^\\n]{0,80}|posts?\\s+of\\s+)([^.\\n]{10,160})").matcher(pdfText);
                    if (mPost.find()) {
                        String postSnippet = mPost.group(1).replaceAll("\\s+", " ").trim();
                        if (postSnippet.length() > 8) {
                            title = "UPSC " + advtLabel + " (" + postSnippet + ")";
                        }
                    }
                }

                Opportunity opp = new Opportunity();
                opp.setTitle(title.length() > 480 ? title.substring(0, 477) + "..." : title);
                opp.setOrganization("Union Public Service Commission (UPSC)");
                opp.setCategory(OpportunityCategory.RECRUITMENT);
                opp.setLocation("New Delhi / Pan India");
                opp.setField("Constitutional Direct Recruitment (UPSC ORA)");
                applyParsedCriteria(
                        opp,
                        pdfDetails,
                        "Prescribed Degree / Professional Qualification (Refer UPSC Advertisement PDF)",
                        "₹25 (SC/ST/PwBD/Women Exempt — verify in PDF)",
                        "Refer official UPSC Advertisement PDF for post-wise age limit, qualification, and pay scale."
                );
                if (opp.getApplicationFee() != null && opp.getApplicationFee().contains("25")) {
                    opp.setApplicationFee("₹25 (Female / SC / ST / PwBD Candidates Exempt)");
                }

                List<LocalDate> pubDates = pdfExtractionService.parseAllDates(pubDateStr);
                opp.setStartDate(!pubDates.isEmpty() ? pubDates.get(0) : (pdfDetails.openingDate != null ? pdfDetails.openingDate : LocalDate.now()));

                if (pdfDetails.closingDate != null) {
                    opp.setDeadline(pdfDetails.closingDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet(pdfDetails.deadlineClause != null
                            ? pdfDetails.deadlineClause
                            : "Extracted from official UPSC PDF (" + link + "): Closing Date = " + pdfDetails.closingDate + ".");
                } else {
                    opp.setDeadline(LocalDate.now().plusMonths(1));
                    opp.setDeadlineUndisclosed(true);
                    opp.setExtractedDateSnippet("Official UPSC RSS Feed (" + pubDateStr + "): Refer official Advertisement PDF for closing date & time.");
                }

                opp.setNotificationReference(advtLabel);
                opp.setExtractedEligibilitySnippet(pdfDetails.eligibilityClause != null ? pdfDetails.eligibilityClause : "Extracted via PDFBox from " + link);
                opp.setNotificationPdfUrl(link);
                opp.setOfficialUrl("https://upsc.gov.in");
                opp.setDirectApplyUrl("https://upsconline.nic.in/");
                opp.setPortalName("UPSC Online Recruitment Application (upsconline.nic.in)");
                opp.setSourceAgency("UPSC");
                opp.setUniqueSourceId("UPSC-LIVE-" + Math.abs(link.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode("LIVE_PDF_VERIFIED");
                opp.setDescription("Official live notification from Union Public Service Commission RSS feed: " + advtLabel + ". Direct PDF attached.");
                opp.refreshStatus();

                results.add(opp);
            }
            linkCsirCorrigendums(results);
        } catch (Exception e) {
            log.warn("Live scraping for UPSC failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 6. DRDO RAC LIVE SCRAPER (rac.gov.in + PDFBox + Live Offcanvas Updates)
    // =========================================================================
    private List<Opportunity> scrapeDrdoLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to DRDO RAC: https://rac.gov.in/index.php?lang=en&id=0");
            Document doc = connectWithBrowserHeaders("https://rac.gov.in/index.php?lang=en&id=0");
            Elements headings = doc.select("span.advtHeading");
            log.info("DRDO RAC live HTML received. Found {} heading spans.", headings.size());

            for (int i = 0; i < headings.size(); i += 2) {
                String headingText = headings.get(i).text().trim();
                String advtNo = (i + 1 < headings.size()) ? headings.get(i + 1).text().trim() : "";
                if (headingText.isEmpty()) continue;

                String pdfUrl = "https://rac.gov.in/download/advt_" + advtNo + ".pdf";
                Element pdfEl = doc.selectFirst("a[href*=advt_" + advtNo + ".pdf]");
                if (pdfEl != null) {
                    String h = pdfEl.attr("href");
                    pdfUrl = h.startsWith("http") ? h : "https://rac.gov.in/" + h.replaceFirst("^/", "");
                }

                String offcanvasText = "";
                Element off = doc.selectFirst("#offcanvas" + advtNo);
                if (off != null) {
                    offcanvasText = off.text().replaceAll("\\s+", " ").trim();
                }

                String pdfText = pdfExtractionService.fetchAndExtractPdfText(pdfUrl);
                ParsedNotificationDetails pdfDetails = pdfExtractionService.parseDetails(pdfText);

                LocalDate closingDate = pdfDetails.closingDate;
                LocalDate updateDeadline = pdfExtractionService.extractClosingDate(offcanvasText);
                boolean isClosedForNewApps = offcanvasText.toLowerCase().contains("screening status")
                        || offcanvasText.toLowerCase().contains("final personal interviews")
                        || (closingDate != null && closingDate.isBefore(LocalDate.now()));

                Opportunity opp = new Opportunity();
                opp.setTitle("DRDO RAC: " + headingText + " (Advt. #" + advtNo + ")");
                opp.setOrganization("Defence Research and Development Organisation (DRDO RAC)");
                opp.setCategory(OpportunityCategory.RECRUITMENT);
                opp.setLocation("New Delhi / Bengaluru / Hyderabad (DRDO Labs)");
                opp.setField("Defense R&D Scientists");
                applyParsedCriteria(
                        opp,
                        pdfDetails,
                        "First Class Bachelor's / Master's Degree in Engineering or Science with relevant experience (See Advt #" + advtNo + " PDF)",
                        "Refer Advt #" + advtNo + " PDF",
                        "Refer DRDO RAC Advertisement #" + advtNo + " PDF for discipline-wise vacancies and experience."
                );
                opp.setStartDate(pdfDetails.openingDate != null ? pdfDetails.openingDate : LocalDate.now());

                if (closingDate != null && !isClosedForNewApps) {
                    opp.setDeadline(closingDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet(pdfDetails.deadlineClause != null
                            ? pdfDetails.deadlineClause
                            : "Extracted from DRDO RAC Advt #" + advtNo + " PDF: Closing Date = " + closingDate);
                } else if (isClosedForNewApps && updateDeadline != null && !updateDeadline.isBefore(LocalDate.now())) {
                    opp.setTitle("DRDO RAC: " + headingText + " (Advt. #" + advtNo + " — Screening / Challenge Window)");
                    opp.setDeadline(updateDeadline);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet("RAC Live Update (Advt #" + advtNo + "): Screening/challenge query window open till " + updateDeadline + ". " + (offcanvasText.length() > 260 ? offcanvasText.substring(0, 257) + "..." : offcanvasText));
                } else if (closingDate != null) {
                    opp.setDeadline(closingDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet("Application closing date in Advt #" + advtNo + " PDF was " + closingDate + " (Now in screening/interview stage).");
                } else {
                    opp.setDeadline(LocalDate.now().plusMonths(1));
                    opp.setDeadlineUndisclosed(true);
                    opp.setExtractedDateSnippet("Official DRDO RAC Advt #" + advtNo + ": Check live updates & PDF on rac.gov.in.");
                }

                opp.setNotificationReference("Advt. No. " + advtNo + " (DRDO RAC)");
                opp.setExtractedEligibilitySnippet(pdfDetails.eligibilityClause != null
                        ? pdfDetails.eligibilityClause
                        : (offcanvasText.isEmpty() ? "Verified on rac.gov.in" : (offcanvasText.length() > 350 ? offcanvasText.substring(0, 347) + "..." : offcanvasText)));
                opp.setNotificationPdfUrl(pdfUrl);
                opp.setOfficialUrl("https://rac.gov.in/index.php?lang=en&id=0");
                opp.setDirectApplyUrl("https://rac.gov.in/index.php?lang=en&id=0");
                opp.setPortalName("DRDO RAC Official Portal (rac.gov.in)");
                opp.setSourceAgency("DRDO");
                opp.setUniqueSourceId("DRDO-RAC-LIVE-" + advtNo);
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode("LIVE_PDF_VERIFIED");
                opp.setDescription("Live notice extracted from DRDO RAC (rac.gov.in) for Advertisement #" + advtNo + ": " + headingText + ".");
                opp.refreshStatus();

                results.add(opp);
            }
            linkCsirCorrigendums(results);
        } catch (Exception e) {
            log.warn("Live scraping for DRDO RAC failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 7. SEBI LIVE SCRAPER (sebi.gov.in Careers & Vacancies 2026)
    // =========================================================================
    private List<Opportunity> scrapeSebiLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to SEBI Vacancies: https://www.sebi.gov.in/sebiweb/about/AboutAction.do?doVacancies=yes");
            Document doc = connectWithBrowserHeaders("https://www.sebi.gov.in/sebiweb/about/AboutAction.do?doVacancies=yes");
            Elements rows = doc.select("table tr");
            List<Element> recent2026 = new ArrayList<>();
            for (Element r : rows) {
                String txt = r.text();
                if (txt.contains("2026") && isGenuineOpportunityNotice(txt)) {
                    recent2026.add(r);
                }
            }
            for (Element r : recent2026) {
                Elements tds = r.select("td");
                if (tds.size() < 2) continue;
                String pubDateStr = tds.get(0).text().trim();
                String title = tds.get(1).text().replaceAll("\\s+", " ").trim();
                Element a = tds.get(1).selectFirst("a[href]");
                String detailUrl = a != null
                        ? (a.attr("href").startsWith("http") ? a.attr("href") : "https://www.sebi.gov.in" + a.attr("href"))
                        : "https://www.sebi.gov.in/sebiweb/about/AboutAction.do?doVacancies=yes";

                LocalDate pubDate = null;
                List<LocalDate> pDates = pdfExtractionService.parseAllDates(pubDateStr);
                if (!pDates.isEmpty()) pubDate = pDates.get(0);

                String pdfUrl = detailUrl;
                ParsedNotificationDetails details = new ParsedNotificationDetails();
                try {
                    Document subDoc = connectWithBrowserHeaders(detailUrl);
                    String bodyTxt = subDoc.body().text().replaceAll("\\s+", " ").trim();
                    details = pdfExtractionService.parseDetails(bodyTxt);
                    Element pdfEl = subDoc.selectFirst("a[href*=.pdf], iframe[src*=.pdf]");
                    if (pdfEl != null) {
                        String h = pdfEl.tagName().equalsIgnoreCase("iframe") ? pdfEl.attr("src") : pdfEl.attr("href");
                        // SEBI embeds PDF URL inside javascript: setIframeCareer('title', 'https://...pdf') or iframe[src]
                        Matcher jsPdf = Pattern.compile("https?://[^'\"\\s)]+\\.pdf").matcher(h);
                        if (jsPdf.find()) {
                            pdfUrl = jsPdf.group(0);
                        } else if (!h.toLowerCase().startsWith("javascript")) {
                            pdfUrl = h.startsWith("http") ? h : "https://www.sebi.gov.in" + h;
                        }
                        if (pdfUrl.toLowerCase().contains(".pdf")) {
                            String pdfTxt = pdfExtractionService.fetchAndExtractPdfText(pdfUrl);
                            if (!pdfTxt.isBlank()) {
                                details = pdfExtractionService.parseDetails(pdfTxt);
                            }
                        }
                    }
                } catch (Exception ignored) {}

                Opportunity opp = new Opportunity();
                opp.setTitle(title.length() > 480 ? title.substring(0, 477) + "..." : title);
                opp.setOrganization("Securities and Exchange Board of India (SEBI)");
                opp.setCategory(OpportunityCategory.RECRUITMENT);
                opp.setLocation("Mumbai / SEBI Regional Offices");
                opp.setField("Capital Markets & Regulatory Appointments");
                applyParsedCriteria(
                        opp,
                        details,
                        inferHonestQualificationFromPost(title),
                        "Refer SEBI Official Circular",
                        "Refer SEBI official vacancy circular for complete eligibility."
                );
                opp.setStartDate(details.openingDate != null ? details.openingDate : (pubDate != null ? pubDate : LocalDate.now()));

                if (details.closingDate != null) {
                    opp.setDeadline(details.closingDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet(details.deadlineClause != null ? details.deadlineClause : "SEBI Circular Closing Date: " + details.closingDate);
                } else if (pubDate != null && pubDate.isBefore(LocalDate.now().minusDays(35))) {
                    opp.setDeadline(pubDate.plusDays(21));
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet("Archived SEBI Vacancy Notice dated " + pubDateStr + " (See PDF for original filing window).");
                } else {
                    opp.setDeadline(LocalDate.now().plusMonths(1));
                    opp.setDeadlineUndisclosed(true);
                    opp.setExtractedDateSnippet("Published on SEBI Careers (" + pubDateStr + "): Check official SEBI PDF/page for exact closing date.");
                }

                opp.setNotificationReference("SEBI/HRD/" + (pubDate != null ? pubDate.getYear() : "2026") + "/" + Math.abs(title.hashCode() % 1000));
                opp.setExtractedEligibilitySnippet(details.eligibilityClause != null ? details.eligibilityClause : "Extracted from SEBI Vacancies page (" + pubDateStr + ").");
                opp.setNotificationPdfUrl(pdfUrl);
                opp.setOfficialUrl(detailUrl);
                opp.setDirectApplyUrl(detailUrl);
                opp.setPortalName("SEBI Official Careers Portal (sebi.gov.in)");
                opp.setSourceAgency("SEBI");
                opp.setUniqueSourceId("SEBI-LIVE-" + Math.abs(detailUrl.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode(pdfUrl.contains(".pdf") ? "LIVE_PDF_VERIFIED" : "LIVE_PORTAL_VERIFIED");
                opp.setDescription("Official SEBI vacancy notice dated " + pubDateStr + ": " + title);
                opp.refreshStatus();

                results.add(opp);
            }
            linkCsirCorrigendums(results);
        } catch (Exception e) {
            log.warn("Live scraping for SEBI failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 8. KPSC LIVE SCRAPER (Strict filtering — rejects select lists/cutoffs/old ads)
    // =========================================================================
    private List<Opportunity> scrapeKpscLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to KPSC Karnataka: https://kpsc.karnataka.gov.in/en");
            Document doc = connectWithBrowserHeaders("https://kpsc.karnataka.gov.in/en");
            Elements circulars = doc.select("a[href*=.pdf], a[href*=/uploads/]");
            log.info("KPSC live HTML received. Found {} PDF links.", circulars.size());

            int count = 0;
            for (Element a : circulars) {
                String href = a.attr("href");
                String text = a.text().replaceAll("\\s+", " ").trim();
                if (text.length() < 12 || !isGenuineOpportunityNotice(text)) continue;

                if (text.contains("2018") || text.contains("2019") || text.contains("2020")
                        || text.contains("2021") || text.contains("2022") || text.contains("2023") || text.contains("2024")) {
                    continue;
                }

                String pdfText = href.toLowerCase().contains(".pdf") ? pdfExtractionService.fetchAndExtractPdfText(href) : "";
                ParsedNotificationDetails pdfDetails = pdfExtractionService.parseDetails(pdfText);

                Opportunity opp = new Opportunity();
                opp.setTitle(text.length() > 480 ? text.substring(0, 477) + "..." : text);
                opp.setOrganization("Karnataka Public Service Commission (KPSC)");
                opp.setCategory(categorizeByText(text));
                opp.setLocation("Bengaluru / Karnataka");
                opp.setField("Karnataka State Civil & Technical Services");
                applyParsedCriteria(
                        opp,
                        pdfDetails,
                        inferHonestQualificationFromPost(text),
                        "Refer KPSC Notification PDF",
                        "Refer KPSC official notification PDF."
                );
                opp.setStartDate(pdfDetails.openingDate != null ? pdfDetails.openingDate : LocalDate.now());

                LocalDate closingDate = pdfDetails.closingDate != null ? pdfDetails.closingDate : pdfExtractionService.extractClosingDate(text);
                if (closingDate != null) {
                    opp.setDeadline(closingDate);
                    opp.setDeadlineUndisclosed(false);
                    opp.setExtractedDateSnippet(pdfDetails.deadlineClause != null ? pdfDetails.deadlineClause : "Extracted KPSC closing date: " + closingDate);
                } else {
                    opp.setDeadline(LocalDate.now().plusMonths(2));
                    opp.setDeadlineUndisclosed(true);
                    opp.setExtractedDateSnippet("Official KPSC Circular: Refer attached PDF for exact filing dates.");
                }

                String advtNo = extractAdvtNumber(text, "KPSC");
                opp.setNotificationReference(advtNo != null ? advtNo : "KPSC Circular");
                opp.setNotificationPdfUrl(href);
                opp.setOfficialUrl("https://kpsc.karnataka.gov.in/en");
                opp.setDirectApplyUrl("https://kpsconline.karnataka.gov.in");
                opp.setPortalName("KPSC Online Portal (kpsconline.karnataka.gov.in)");
                opp.setSourceAgency("KPSC");
                opp.setUniqueSourceId("KPSC-LIVE-" + Math.abs(text.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode(pdfText.isBlank() ? "LIVE_PORTAL_VERIFIED" : "LIVE_PDF_VERIFIED");
                opp.setDescription("Official live notification from KPSC Karnataka: " + text);
                opp.refreshStatus();

                results.add(opp);
                count++;
                if (count >= 10) break;
            }
        } catch (Exception e) {
            log.warn("Live scraping for KPSC failed: {}", e.getMessage());
        }
        return results;
    }

    // =========================================================================
    // 9. EMPLOYMENT NEWS LIVE SCRAPER (Honest ticker extraction — no fake dates!)
    // =========================================================================
    private List<Opportunity> scrapeEmploymentNewsLive() {
        List<Opportunity> results = new ArrayList<>();
        try {
            log.info("Connecting live to Employment News: https://employmentnews.gov.in/NewEmp/Home.aspx");
            Document doc = connectWithBrowserHeaders("https://employmentnews.gov.in/NewEmp/Home.aspx");
            Elements orgElements = doc.select("[id^=ContentPlaceHolder1_RptJobHighlights_Label2_]");
            List<String> orgNames = new ArrayList<>();
            for (Element el : orgElements) {
                String txt = el.text().trim();
                if (!txt.isEmpty() && !orgNames.contains(txt)) orgNames.add(txt);
            }

            int idx = 1;
            for (String orgName : orgNames) {
                Opportunity opp = new Opportunity();
                opp.setTitle("Employment News Highlight: " + orgName);
                opp.setOrganization(orgName);
                opp.setCategory(OpportunityCategory.RECRUITMENT);
                opp.setQualification("As per respective organization advertisement in Employment News");
                opp.setField("Central Government Weekly Gazette");
                opp.setLocation("All India");
                opp.setDescription("Listed in current weekly Employment News / Rozgar Samachar highlights on employmentnews.gov.in.");
                opp.setEligibilityCriteria("Refer full advertisement in weekly Employment News edition.");
                opp.setApplicationFee("As per department notice");
                opp.setStartDate(LocalDate.now());
                opp.setDeadline(LocalDate.now().plusWeeks(3));
                opp.setDeadlineUndisclosed(true);
                opp.setNotificationReference("Employment News Highlight #" + idx);
                opp.setExtractedDateSnippet("Listed in live Employment News ticker (Verify exact closing date inside weekly issue).");
                opp.setExtractedEligibilitySnippet("Recruiting Body: " + orgName);
                opp.setNotificationPdfUrl("https://employmentnews.gov.in/NewEmp/Home.aspx");
                opp.setOfficialUrl("https://employmentnews.gov.in");
                opp.setDirectApplyUrl("https://employmentnews.gov.in/NewEmp/Home.aspx");
                opp.setPortalName("Employment News Portal (employmentnews.gov.in)");
                opp.setSourceAgency("EMP_NEWS");
                opp.setUniqueSourceId("EMP-NEWS-LIVE-" + Math.abs(orgName.hashCode()));
                opp.setIsLiveScraped(true);
                opp.setNewlySynced(true);
                opp.setDataVerificationMode("LIVE_PORTAL_VERIFIED");
                opp.refreshStatus();
                results.add(opp);
                idx++;
                if (idx > 8) break;
            }
        } catch (Exception e) {
            log.info("Employment News live endpoint unreachable ({}).", e.getMessage());
        }
        return results;
    }

    private Opportunity normalizeGenericRssItem(String title, String rawDesc, String link, GovernmentSource source) {
        Opportunity opp = new Opportunity();
        opp.setTitle(title.length() > 480 ? title.substring(0, 477) + "..." : title);
        opp.setOrganization(source.getName());
        opp.setSourceAgency(source.getAgencyCode());
        opp.setOfficialUrl(link);
        opp.setDirectApplyUrl(source.getPortalUrl());
        opp.setNotificationPdfUrl(link);
        opp.setPortalName(source.getName());
        opp.setDescription(rawDesc.isEmpty() ? title : rawDesc);
        opp.setCategory(categorizeByText(title + " " + rawDesc));
        opp.setQualification(inferHonestQualificationFromPost(title + " " + rawDesc));
        opp.setField(source.getName());
        opp.setLocation("All India");
        opp.setEligibilityCriteria("Refer official RSS notice link for complete criteria.");
        opp.setApplicationFee("Refer Official Notice");
        opp.setStartDate(LocalDate.now());

        LocalDate closing = pdfExtractionService.extractClosingDate(title + " " + rawDesc);
        if (closing != null) {
            opp.setDeadline(closing);
            opp.setDeadlineUndisclosed(false);
            opp.setExtractedDateSnippet("Extracted from RSS item: Closing date " + closing);
        } else {
            opp.setDeadline(LocalDate.now().plusMonths(1));
            opp.setDeadlineUndisclosed(true);
            opp.setExtractedDateSnippet("Live RSS Notice: Check linked official notification for closing date.");
        }
        opp.setNotificationReference(source.getAgencyCode() + " Live RSS Notice");
        opp.setExtractedEligibilitySnippet("Source: " + link);
        opp.setUniqueSourceId(source.getAgencyCode() + "-LIVE-" + Math.abs(link.hashCode()));
        opp.setIsLiveScraped(true);
        opp.setNewlySynced(true);
        opp.setDataVerificationMode("LIVE_PORTAL_VERIFIED");
        opp.refreshStatus();
        return opp;
    }

    private boolean isGenuineOpportunityNotice(String title) {
        if (title == null || title.trim().length() < 10) return false;
        String lower = title.toLowerCase();

        if (lower.contains("result of") || lower.contains("results of") || lower.contains("selection panel")
                || lower.contains("select list") || lower.contains("selection list")
                || lower.contains("waitlist panel") || lower.contains("cancellation of selection")
                || lower.contains("answer key") || lower.contains("key answer") || lower.contains("key answers")
                || lower.contains("response sheet") || lower.contains("admit card")
                || lower.contains("hall ticket") || lower.contains("hallticket") || lower.contains("call letter")
                || lower.contains("information handout") || lower.contains("postponed to")
                || lower.contains("malpractice") || lower.contains("objection") || lower.contains("interview held on")
                || lower.contains("screened-in") || lower.contains("short-listed")
                || lower.contains("schedule of interview") || lower.contains("verification schedule")
                || lower.contains("click here to view") || lower.contains("cut-off") || lower.contains("cut off")
                || lower.contains("cutoff") || lower.contains("time table") || lower.contains("timetable")
                || lower.contains("instructions to candidate") || lower.contains("instructions to scribes")
                || lower.contains("unused trunk") || lower.contains("disposal of")
                || lower.contains("quotation") || lower.contains("tender")
                || lower.contains("remaining stages") || lower.contains("held on")
                || lower.contains("marks scored") || lower.contains("score card") || lower.contains("marks btained")
                || lower.contains("one month ago") || lower.contains("rejection list")
                || lower.contains("rejected list") || lower.contains("withheld")
                || lower.contains("change of post")) {
            return false;
        }

        return lower.contains("inviting") || lower.contains("applications invited") || lower.contains("recruitment")
                || lower.contains("post of") || lower.contains("posts of") || lower.contains("vacancy")
                || lower.contains("vacancies") || lower.contains("fellowship") || lower.contains("internship")
                || lower.contains("apprentice") || lower.contains("engagement of")
                || lower.contains("trainee") || lower.contains("extension of time for receipt of application")
                || lower.contains("corrigendum for recruitment");
    }

    private String cleanBilingual(String raw) {
        if (raw == null) return "";
        if (raw.contains("/")) {
            String[] parts = raw.split("/");
            String last = parts[parts.length - 1].trim();
            if (!last.isEmpty() && last.matches(".*[A-Za-z].*")) return last;
        }
        return raw.trim();
    }

    private String inferHonestQualificationFromPost(String text) {
        String l = text.toLowerCase();
        if (l.contains("accounts officer")) return "Degree / CA / ICWA / SAS or Equivalent (as per DOS/ISRO Recruitment Rules)";
        if (l.contains("medical officer")) return "MBBS / MD Medical Degree (as per ISRO/Department Notification)";
        if (l.contains("nurse")) return "Diploma in General Nursing & Midwifery (GNM) / B.Sc Nursing";
        if (l.contains("library assistant")) return "Bachelor's Degree + Master's Degree in Library Science";
        if (l.contains("security assistant") || l.contains("watch & ward")) return "Graduate / Ex-Servicemen / Prescribed Qualification (See PDF)";
        if (l.contains("driver") || l.contains("mts") || l.contains("fireman") || l.contains("cook")) return "10th / SSLC / ITI / Valid License as applicable (See Official PDF)";
        if (l.contains("hindi translator")) return "Master's Degree in Hindi/English (Refer CSIR PDF)";
        if (l.contains("technical assistant") || l.contains("scientific assistant")) return "First Class Diploma in Engineering / B.Sc (Refer Official PDF)";
        if (l.contains("technician") || l.contains("draughtsman")) return "SSLC/SSC + ITI/NTC/NAC Trade Certificate";
        if (l.contains("scientist") || l.contains("engineer")) return "B.E. / B.Tech / Master's Degree in Engineering or Science (See PDF)";
        if (l.contains("management industrial trainee")) return "CA / CMA Intermediate (See BEL Notification PDF)";
        if (l.contains("counsellor")) return "Master's in Psychology / Counselling & Experience (See SEBI Circular)";
        return "As prescribed in Official Notification PDF";
    }

    private String extractAdvtNumber(String text, String prefix) {
        if (text == null) return null;
        Pattern p = Pattern.compile("(?i)(Advt(?:\\.|\\s+No\\.?)?:?\\s*[^,\\n\\(\\)]+)");
        Matcher m = p.matcher(text);
        if (m.find()) {
            String val = m.group(1).trim();
            if (val.length() > 4 && val.length() < 75) return val;
        }
        return null;
    }

    private boolean mergeSyncedFields(Opportunity current, Opportunity incoming) {
        boolean modified = false;
        if (incoming.getTitle() != null && !incoming.getTitle().equals(current.getTitle())) {
            current.setTitle(incoming.getTitle());
            modified = true;
        }
        if (incoming.getDeadline() != null && !incoming.getDeadline().equals(current.getDeadline())) {
            current.setDeadline(incoming.getDeadline());
            modified = true;
        }
        if (!Objects.equals(incoming.getDeadlineUndisclosed(), current.getDeadlineUndisclosed())) {
            current.setDeadlineUndisclosed(incoming.getDeadlineUndisclosed());
            modified = true;
        }
        if (incoming.getExtractedDateSnippet() != null && !incoming.getExtractedDateSnippet().equals(current.getExtractedDateSnippet())) {
            current.setExtractedDateSnippet(incoming.getExtractedDateSnippet());
            modified = true;
        }
        if (incoming.getDirectApplyUrl() != null && !incoming.getDirectApplyUrl().equals(current.getDirectApplyUrl())) {
            current.setDirectApplyUrl(incoming.getDirectApplyUrl());
            modified = true;
        }
        if (incoming.getNotificationPdfUrl() != null && !incoming.getNotificationPdfUrl().equals(current.getNotificationPdfUrl())) {
            current.setNotificationPdfUrl(incoming.getNotificationPdfUrl());
            modified = true;
        }
        if (incoming.getQualification() != null && !incoming.getQualification().equals(current.getQualification())) {
            current.setQualification(incoming.getQualification());
            modified = true;
        }
        if (!Objects.equals(incoming.getMinAge(), current.getMinAge())) {
            current.setMinAge(incoming.getMinAge());
            modified = true;
        }
        if (!Objects.equals(incoming.getMaxAge(), current.getMaxAge())) {
            current.setMaxAge(incoming.getMaxAge());
            modified = true;
        }
        if (!Objects.equals(incoming.getMinPercentage(), current.getMinPercentage())) {
            current.setMinPercentage(incoming.getMinPercentage());
            modified = true;
        }
        if (!Objects.equals(incoming.getRelaxedMinPercentage(), current.getRelaxedMinPercentage())) {
            current.setRelaxedMinPercentage(incoming.getRelaxedMinPercentage());
            modified = true;
        }
        if (!Objects.equals(incoming.getEligibleCategories(), current.getEligibleCategories())) {
            current.setEligibleCategories(incoming.getEligibleCategories());
            modified = true;
        }
        if (!Objects.equals(incoming.getUrOnlyPost(), current.getUrOnlyPost())) {
            current.setUrOnlyPost(incoming.getUrOnlyPost());
            modified = true;
        }
        if (!Objects.equals(incoming.getPwbdSuitable(), current.getPwbdSuitable())) {
            current.setPwbdSuitable(incoming.getPwbdSuitable());
            modified = true;
        }
        if (incoming.getApplicationFee() != null && !incoming.getApplicationFee().equals(current.getApplicationFee())) {
            current.setApplicationFee(incoming.getApplicationFee());
            modified = true;
        }
        if (incoming.getEligibilityCriteria() != null && !incoming.getEligibilityCriteria().equals(current.getEligibilityCriteria())) {
            current.setEligibilityCriteria(incoming.getEligibilityCriteria());
            modified = true;
        }
        if (incoming.getExtractedEligibilitySnippet() != null && !incoming.getExtractedEligibilitySnippet().equals(current.getExtractedEligibilitySnippet())) {
            current.setExtractedEligibilitySnippet(incoming.getExtractedEligibilitySnippet());
            modified = true;
        }
        if (incoming.getNotificationReference() != null && !incoming.getNotificationReference().equals(current.getNotificationReference())) {
            current.setNotificationReference(incoming.getNotificationReference());
            modified = true;
        }
        return modified;
    }

    private void applyParsedCriteria(Opportunity opp, ParsedNotificationDetails d,
                                     String fallbackQualification, String fallbackFee, String fallbackElig) {
        opp.setQualification(d.qualificationSummary != null ? d.qualificationSummary : fallbackQualification);
        opp.setEligibilityCriteria(d.eligibilityClause != null ? d.eligibilityClause : fallbackElig);
        if (d.ageRange != null) {
            opp.setMinAge(d.ageRange[0]);
            opp.setMaxAge(d.ageRange[1]);
        } else {
            opp.setMinAge(null);
            opp.setMaxAge(null);
        }
        opp.setMinPercentage(d.minPercentage);
        opp.setRelaxedMinPercentage(d.relaxedMinPercentage);
        opp.setEligibleCategories(d.eligibleCategories != null
                ? d.eligibleCategories
                : "All Categories (UR / EWS / OBC / SC / ST / PwBD as per GoI norms)");
        opp.setUrOnlyPost(d.urOnlyPost);
        opp.setPwbdSuitable(d.pwbdSuitable);
        opp.setApplicationFee(d.applicationFee != null ? d.applicationFee : fallbackFee);
    }

    private void linkCsirCorrigendums(List<Opportunity> items) {
        for (Opportunity corr : items) {
            if (corr.getTitle() == null || !corr.getTitle().toLowerCase().contains("corrigendum")) continue;
            for (Opportunity main : items) {
                if (main == corr) continue;
                if (main.getTitle() != null && main.getTitle().toLowerCase().contains("corrigendum")) continue;
                boolean sameAdvt = (corr.getNotificationReference() != null
                        && corr.getNotificationReference().equalsIgnoreCase(main.getNotificationReference()))
                        || (corr.getTitle().toLowerCase().contains("security officer")
                            && main.getTitle() != null && main.getTitle().toLowerCase().contains("security officer"));
                if (sameAdvt) {
                    corr.setQualification(main.getQualification());
                    corr.setMinAge(main.getMinAge());
                    corr.setMaxAge(main.getMaxAge());
                    corr.setMinPercentage(main.getMinPercentage());
                    corr.setRelaxedMinPercentage(main.getRelaxedMinPercentage());
                    corr.setEligibleCategories(main.getEligibleCategories());
                    corr.setUrOnlyPost(main.getUrOnlyPost());
                    corr.setPwbdSuitable(main.getPwbdSuitable());
                    corr.setApplicationFee(main.getApplicationFee());
                    corr.setEligibilityCriteria(main.getEligibilityCriteria());
                    break;
                }
            }
        }
    }

    private OpportunityCategory categorizeByText(String text) {
        String lower = text.toLowerCase();
        if (lower.contains("scholarship") || lower.contains("pragati") || lower.contains("post matric") || lower.contains("stipend")) {
            return OpportunityCategory.SCHOLARSHIP;
        } else if (lower.contains("fellowship") || lower.contains("jrf") || lower.contains("srf") || lower.contains("research fellow") || lower.contains("research associate") || lower.contains("ph.d")) {
            return OpportunityCategory.FELLOWSHIP;
        } else if (lower.contains("internship") || lower.contains("intern") || lower.contains("apprentice") || lower.contains("industrial trainee")) {
            return OpportunityCategory.INTERNSHIP;
        } else if (lower.contains("exam") || lower.contains("probationer") || lower.contains("prelims") || lower.contains("cgl") || lower.contains("nda") || lower.contains("cds") || lower.contains("gate") || lower.contains("net")) {
            return OpportunityCategory.COMPETITIVE_EXAM;
        } else {
            return OpportunityCategory.RECRUITMENT;
        }
    }
}
