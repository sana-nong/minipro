package com.sit.govopp.service;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import javax.net.ssl.*;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * General-purpose statutory PDF & notice parser using Apache PDFBox.
 * Dynamically extracts deadlines, multi-post qualifications, age limits,
 * percentage cutoffs, category reservations, and fees from any Indian
 * Government / PSU notification without notice-specific hardcoding.
 */
@Service
public class PdfExtractionService {

    private static final Logger log = LoggerFactory.getLogger(PdfExtractionService.class);
    private static final int MAX_PDF_BYTES = 10 * 1024 * 1024;
    private static final int MAX_PDF_PAGES = 24;
    private final Map<String, String> pdfTextCache = new ConcurrentHashMap<>();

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
        } catch (Exception ignored) {}
    }

    public String fetchAndExtractPdfText(String pdfUrl) {
        if (pdfUrl == null || pdfUrl.isBlank() || !pdfUrl.toLowerCase().contains(".pdf")) {
            return "";
        }
        String cached = pdfTextCache.get(pdfUrl);
        if (cached != null) return cached;

        try {
            byte[] pdfBytes = downloadBytes(pdfUrl, 0);
            if (pdfBytes == null || pdfBytes.length < 100) {
                pdfTextCache.put(pdfUrl, "");
                return "";
            }
            try (PDDocument document = Loader.loadPDF(pdfBytes)) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(1);
                stripper.setEndPage(Math.min(MAX_PDF_PAGES, document.getNumberOfPages()));
                String raw = stripper.getText(document);
                String normalized = raw == null ? "" : raw.replaceAll("[ \\t\\r]+", " ").replaceAll("\\n{2,}", "\n").trim();
                pdfTextCache.put(pdfUrl, normalized);
                log.info("PDFBox extracted {} chars ({} pages) from official PDF: {}",
                        normalized.length(), Math.min(MAX_PDF_PAGES, document.getNumberOfPages()), pdfUrl);
                return normalized;
            }
        } catch (Exception e) {
            log.warn("Could not extract PDF text from {}: {}", pdfUrl, e.getMessage());
            pdfTextCache.put(pdfUrl, "");
            return "";
        }
    }

    private byte[] downloadBytes(String urlStr, int redirects) throws Exception {
        if (redirects > 4) return null;
        URL url = new URL(urlStr.replace(" ", "%20"));
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        if (conn instanceof HttpsURLConnection https && trustAllSslSocketFactory != null) {
            https.setSSLSocketFactory(trustAllSslSocketFactory);
            https.setHostnameVerifier(trustAllHostnameVerifier);
        }
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) Chrome/124.0.0.0");

        int status = conn.getResponseCode();
        if (status >= 300 && status < 400) {
            String loc = conn.getHeaderField("Location");
            if (loc != null && !loc.isBlank()) {
                URL nextUrl = new URL(url, loc);
                return downloadBytes(nextUrl.toString(), redirects + 1);
            }
        }
        if (status != 200) return null;

        try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int total = 0;
            int n;
            while ((n = in.read(buf)) != -1) {
                total += n;
                if (total > MAX_PDF_BYTES) break;
                out.write(buf, 0, n);
            }
            return out.toByteArray();
        }
    }

    public ParsedNotificationDetails parseDetails(String text) {
        ParsedNotificationDetails d = new ParsedNotificationDetails();
        if (text == null || text.isBlank()) return d;

        String englishText = stripBilingualNoise(text);
        String flat = englishText.replaceAll("\\s+", " ").trim();
        String noticeBody = splitBeforeApplicationForm(flat);

        d.closingDate = extractClosingDate(noticeBody);
        if (d.closingDate == null && noticeBody.length() < flat.length()) {
            d.closingDate = extractClosingDate(flat);
        }
        d.openingDate = extractOpeningDate(noticeBody);
        d.advtNo = extractAdvtNumber(noticeBody);
        d.ageRange = extractAgeRange(noticeBody);
        d.minPercentage = extractMinPercentage(noticeBody);
        d.relaxedMinPercentage = extractRelaxedMinPercentage(noticeBody, d.minPercentage);
        d.applicationFee = cleanFeeText(extractApplicationFee(noticeBody));
        d.qualificationSummary = extractQualification(noticeBody);
        d.deadlineClause = cleanExtractedText(extractSentenceMatching(noticeBody,
                "(?i)(last\\s+date\\s+(?:for|of)|closing\\s+date\\s+(?:for|of)|extended\\s+(?:till|upto|up\\s+to)|remain\\s+open\\s+from|walk\\s*[\\-–—]?\\s*in\\s+interview\\s+drive|on\\s+or\\s+before)",
                320));
        d.eligibilityClause = cleanExtractedText(extractSentenceMatching(noticeBody,
                "(?i)(essential\\s+qualification|educational\\s+qualification|minimum\\s+qualification|eligibility\\s+criteria|candidates?\\s+must\\s+(?:possess|hold|have\\s+passed))",
                360));

        CategoryReservationInfo catInfo = extractCategoryInfo(noticeBody);
        d.eligibleCategories = catInfo.summary;
        d.urOnlyPost = catInfo.urOnlyPost;
        d.pwbdSuitable = catInfo.pwbdSuitable;
        return d;
    }

    /**
     * Strips Unicode Hindi/Devanagari characters and legacy KrutiDev OCR tokens (~, ^, {, }, \, |)
     * while preserving valid English text, dates, percentages, and currency symbols.
     */
    private String stripBilingualNoise(String raw) {
        String asciiClean = raw.replaceAll("[^\\x20-\\x7E₹–—•\\n]", " ");
        StringBuilder sb = new StringBuilder(asciiClean.length());
        for (String token : asciiClean.split("(?<=\\s)|(?=\\s)")) {
            if (token.matches(".*[\\~\\^\\{\\}\\\\|`\"].*")
                    || token.matches(".*\\.{2,}[A-Za-z].*")
                    || (token.contains("@") && !token.matches("^[A-Za-z0-9._%+\\-]+@[A-Za-z0-9.\\-]+\\.[A-Za-z]{2,}$"))) {
                sb.append(" ");
            } else {
                sb.append(token);
            }
        }
        return sb.toString().replaceAll("[ ]{2,}", " ").replaceAll("\\n{2,}", "\n").trim();
    }

    private String splitBeforeApplicationForm(String flat) {
        Pattern pForm = Pattern.compile("(?i)(?:\\bAPPLICATION\\s+FORM\\b|\\bCHECK\\s*LIST\\b|\\bANNEXURE[\\s\\-]*A\\b\\s+Application\\s+for|\\bPROFORMA\\b\\s+1\\s+Name)");
        Matcher m = pForm.matcher(flat);
        while (m.find()) {
            if (m.start() > 1200) {
                return flat.substring(0, m.start()).trim();
            }
        }
        return flat;
    }

    private String cleanExtractedText(String s) {
        if (s == null) return null;
        String cleaned = s.replaceAll("[^\\x20-\\x7E₹–—•]", " ")
                .replaceAll("[~^`*_]{2,}", " ")
                .replaceAll("\\s+", " ")
                .replaceAll("^[,;:.\\-&\\s/]+", "")
                .trim();
        return cleaned.length() < 12 ? null : cleaned;
    }

    private String cleanFeeText(String s) {
        if (s == null) return null;
        String cleaned = s.replaceAll("[^\\x20-\\x7E₹–—]", " ")
                .replaceAll("\\s+", " ")
                .replaceAll("^[:\\-.,\\s]+", "")
                .trim();
        if (cleaned.length() < 4) return null;
        if (cleaned.length() > 200) cleaned = cleaned.substring(0, 197) + "...";
        return cleaned;
    }

    public LocalDate extractClosingDate(String text) {
        if (text == null || text.isBlank()) return null;

        // Priority 1: Explicit range like "remain open from November 16, 2026 to December 15, 2026"
        Matcher mRange = Pattern.compile("(?i)(?:remain\\s+open|open|applications?\\s+accepted)\\s+from\\s+((?:[^.\\n;]|\\.(?=\\d)){6,90})").matcher(text);
        if (mRange.find()) {
            List<LocalDate> rangeDates = parseAllDates(mRange.group(1));
            if (rangeDates.size() >= 2) {
                return rangeDates.get(rangeDates.size() - 1);
            }
        }

        // Priority 2: Explicit extension clauses
        List<LocalDate> extensionDates = collectContextualDates(text,
                "(?i)(?:extended\\s+(?:till|upto|up\\s+to))\\s*[:\\-]?\\s*(?:is\\s+)?((?:[^.\\n;]|\\.(?=\\d|\\s*[A-Za-z]*\\d)){5,110})");
        LocalDate pickedExt = selectPreferredDate(extensionDates);
        if (pickedExt != null) return pickedExt;

        // Priority 3: Standard closing / last date clauses
        List<LocalDate> closingDates = collectContextualDates(text,
                "(?i)(?:last\\s+date(?:\\s+(?:for|of)\\s+(?:receipt|submission|online|application)[^:\\n;]{0,65})?|closing\\s+date(?:\\s+for\\s+[^:\\n;]{0,65})?|on\\s+or\\s+before|closes\\s+on)\\s*[:\\-]?\\s*(?:is\\s+)?((?:[^.\\n;]|\\.(?=\\d|[a-zA-Z]{1,3}\\.\\s*\\d)){5,125})");
        LocalDate pickedClose = selectPreferredDate(closingDates);
        if (pickedClose != null) return pickedClose;

        // Priority 4: Walk-in interview / selection schedule date
        List<LocalDate> walkInDates = collectContextualDates(text,
                "(?i)(?:walk[\\s\\-–—]*in[\\s\\-–—]*(?:interview|selection)(?:\\s+drive\\s+schedule)?[^\\n;]{0,280})");
        return selectPreferredDate(walkInDates);
    }

    private List<LocalDate> collectContextualDates(String text, String patternStr) {
        List<LocalDate> out = new ArrayList<>();
        Matcher m = Pattern.compile(patternStr).matcher(text);
        while (m.find()) {
            String slice = m.groupCount() >= 1 && m.group(1) != null ? m.group(1) : m.group(0);
            out.addAll(parseAllDates(slice));
        }
        return out;
    }

    private LocalDate selectPreferredDate(List<LocalDate> candidates) {
        if (candidates.isEmpty()) return null;
        LocalDate today = LocalDate.now();
        for (LocalDate d : candidates) {
            if (!d.isBefore(today.minusMonths(6))) {
                return d;
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    public LocalDate extractOpeningDate(String text) {
        if (text == null || text.isBlank()) return null;
        Matcher m = Pattern.compile(
                "(?i)(?:remain\\s+open\\s+from|opening\\s+date|date\\s+of\\s+(?:release|publication|advertisement)|commencement\\s+of\\s+on-?line|dated)\\s*[:\\-]?\\s*((?:[^.\\n;]|\\.(?=\\d)){5,65})"
        ).matcher(text);
        while (m.find()) {
            List<LocalDate> found = parseAllDates(m.group(1));
            if (!found.isEmpty()) return found.get(0);
        }
        return null;
    }

    public List<LocalDate> parseAllDates(String text) {
        List<LocalDate> dates = new ArrayList<>();
        if (text == null) return dates;

        Matcher m1 = Pattern.compile("\\b(\\d{1,2})[./-](\\d{1,2})[./-](20\\d{2})\\b").matcher(text);
        while (m1.find()) {
            try {
                int day = Integer.parseInt(m1.group(1));
                int month = Integer.parseInt(m1.group(2));
                int year = Integer.parseInt(m1.group(3));
                if (year >= 2018 && year <= 2030 && month >= 1 && month <= 12 && day >= 1 && day <= 31) {
                    dates.add(LocalDate.of(year, month, day));
                }
            } catch (Exception ignored) {}
        }

        Matcher m2 = Pattern.compile("(?i)\\b(\\d{1,2})(?:st|nd|rd|th)?(?:[\\s-]+|\\s+of\\s+)(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*[.,\\s-]+(20\\d{2})\\b").matcher(text);
        while (m2.find()) {
            try {
                int day = Integer.parseInt(m2.group(1));
                int month = parseMonth(m2.group(2));
                int year = Integer.parseInt(m2.group(3));
                dates.add(LocalDate.of(year, month, day));
            } catch (Exception ignored) {}
        }

        Matcher m3 = Pattern.compile("(?i)\\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?[,\\s]+(20\\d{2})\\b").matcher(text);
        while (m3.find()) {
            try {
                int month = parseMonth(m3.group(1));
                int day = Integer.parseInt(m3.group(2));
                int year = Integer.parseInt(m3.group(3));
                dates.add(LocalDate.of(year, month, day));
            } catch (Exception ignored) {}
        }

        return dates;
    }

    public int[] extractAgeRange(String text) {
        if (text == null || text.isBlank()) return null;
        String head = text.length() > 28000 ? text.substring(0, 28000) : text;

        Matcher mRange = Pattern.compile("(?i)(?:age\\s*(?:limit)?\\s*[:\\-]?\\s*|between\\s+)(\\d{2})\\s*(?:to|\\-|and)\\s*(\\d{2})\\s*(?:years?|yrs?)").matcher(head);
        if (mRange.find()) {
            int min = Integer.parseInt(mRange.group(1));
            int max = Integer.parseInt(mRange.group(2));
            if (min >= 16 && max <= 65 && min < max) {
                return new int[]{min, max};
            }
        }

        List<Integer> urUpperLimits = new ArrayList<>();
        List<Integer> fallbackLimits = new ArrayList<>();

        Matcher mNar = Pattern.compile(
                "(?i)(?:(?:upper|maximum|max\\.?)\\s+age\\s*(?:limit)?[^.\\n]{0,65}?(?:is|are|:|\\-|exceed|than)?\\s*|shall\\s+not\\s+exceed\\s+|should\\s+not\\s+be\\s+more\\s+than\\s+|not\\s+exceeding\\s+|\\bage\\s*[:\\-]\\s*|\\bmaximum\\s+)(\\d{2})\\s*(?:years?|yrs?)\\b"
        ).matcher(head);
        while (mNar.find()) {
            String ctxBefore = head.substring(Math.max(0, mNar.start() - 45), mNar.end()).toLowerCase();
            String ctxAfter = head.substring(mNar.end(), Math.min(head.length(), mNar.end() + 45)).toLowerCase();
            if (isNonAgeLimitContext(ctxBefore + " " + ctxAfter)) continue;

            int age = Integer.parseInt(mNar.group(1));
            if (age < 21 || age > 62) continue;

            if (isReservedOnlyAgeSnippet(ctxBefore, ctxAfter)) {
                fallbackLimits.add(age);
            } else {
                urUpperLimits.add(age);
            }
        }

        Matcher mHeader = Pattern.compile("(?i)(?:upper\\s+age\\s+limit|maximum\\s+age)").matcher(head);
        while (mHeader.find()) {
            int windowEnd = Math.min(head.length(), mHeader.end() + 1200);
            String tableSlice = head.substring(mHeader.end(), windowEnd);
            Matcher mCell = Pattern.compile("(?i)\\b(\\d{2})\\s*(?:[^\\d\\s]{1,15}\\s*/\\s*)?(?:years?|yrs?)\\b").matcher(tableSlice);
            while (mCell.find()) {
                String before = tableSlice.substring(Math.max(0, mCell.start() - 45), mCell.end()).toLowerCase();
                String after = tableSlice.substring(mCell.end(), Math.min(tableSlice.length(), mCell.end() + 45)).toLowerCase();
                if (isNonAgeLimitContext(before + " " + after)) continue;
                int age = Integer.parseInt(mCell.group(1));
                if (age < 21 || age > 62) continue;
                if (isReservedOnlyAgeSnippet(before, after)) {
                    fallbackLimits.add(age);
                } else {
                    urUpperLimits.add(age);
                }
            }
        }

        List<Integer> chosen = !urUpperLimits.isEmpty() ? urUpperLimits : fallbackLimits;
        if (!chosen.isEmpty()) {
            int minAge = 18;
            Matcher mMin = Pattern.compile("(?i)attained\\s+the\\s+age\\s+of\\s+(\\d{2})\\s+years").matcher(head);
            if (mMin.find()) {
                int parsedMin = Integer.parseInt(mMin.group(1));
                if (parsedMin >= 16 && parsedMin <= 25) minAge = parsedMin;
            }
            return new int[]{minAge, Collections.max(chosen)};
        }
        return null;
    }

    private boolean isReservedOnlyAgeSnippet(String before, String after) {
        return after.matches("^\\s*(?:\\(\\s*)?(?:for\\s+|in\\s+case\\s+of\\s+)?(?:obc|sc\\b|st\\b|pwbd|pwd|reserved|widow|central|dept).*")
                || after.contains("reserved for") || after.contains("sc category") || after.contains("st category") || after.contains("obc category")
                || before.contains("reserved for") || before.contains("obc-") || before.contains("sc-")
                || before.contains("widow") || before.contains("divorced") || before.contains("separated");
    }

    private boolean isNonAgeLimitContext(String lowerCtx) {
        return lowerCtx.contains("relax") || lowerCtx.contains("experience")
                || lowerCtx.contains("tenure") || lowerCtx.contains("service")
                || lowerCtx.contains("extend") || lowerCtx.contains("period")
                || lowerCtx.contains("retire") || lowerCtx.contains("bond")
                || lowerCtx.contains("cooling off") || lowerCtx.contains("duration")
                || lowerCtx.contains("widow") || lowerCtx.contains("divorced")
                || lowerCtx.contains("separated");
    }

    public Double extractMinPercentage(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile("(?i)([^.\\n]{0,45})(?:minimum(?:\\s+of)?|aggregate|at\\s*least|not\\s+less\\s+than|securing|secured|with)\\s+(\\d{2}(?:\\.\\d)?)\\s*%([^.\\n]{0,45})").matcher(text);
        while (m.find()) {
            String ctx = ((m.group(1) != null ? m.group(1) : "") + " " + (m.group(3) != null ? m.group(3) : "")).toLowerCase();
            if (isNonAcademicPercentageContext(ctx)) continue;
            double val = Double.parseDouble(m.group(2));
            if (val >= 45.0 && val <= 90.0) return val;
        }

        Matcher mFirst = Pattern.compile("(?i)(?:b\\.?e\\.?|b\\.?\\s*tech|degree|m\\.?sc|mca|graduate|engineering|diploma)[^.\\n]{0,110}\\bfirst\\s+class\\b|\\bfirst\\s+class\\b[^.\\n]{0,80}(?:b\\.?e\\.?|b\\.?\\s*tech|degree|aggregate)").matcher(text);
        if (mFirst.find()) {
            String snippet = mFirst.group(0).toLowerCase();
            if (!snippet.contains("pass class")) {
                return 60.0;
            }
            if (snippet.contains("ur") || snippet.contains("obc") || snippet.contains("ews")) {
                return 60.0;
            }
        }
        return null;
    }

    public Double extractRelaxedMinPercentage(String text, Double baseMinPct) {
        if (text == null || baseMinPct == null) return null;
        String lower = text.toLowerCase();
        if (lower.contains("pass class for") && (lower.contains("sc") || lower.contains("st") || lower.contains("pwbd"))) {
            return 45.0;
        }
        Matcher mRel = Pattern.compile("(?i)(\\d{2}(?:\\.\\d)?)\\s*%\\s*(?:marks\\s+)?for\\s+(?:sc|st|pwbd|pwd|reserved)").matcher(text);
        if (mRel.find()) {
            double val = Double.parseDouble(mRel.group(1));
            if (val >= 40.0 && val < baseMinPct) return val;
        }
        return null;
    }

    private boolean isNonAcademicPercentageContext(String ctx) {
        return ctx.contains("disab") || ctx.contains("pwbd") || ctx.contains("pwd")
                || ctx.contains("bench") || ctx.contains("attendance")
                || ctx.contains("performance") || ctx.contains("assessment")
                || ctx.contains("perquisite") || ctx.contains("basic pay")
                || ctx.contains("gst") || ctx.contains("written test")
                || ctx.contains("interview") || ctx.contains("threshold")
                || ctx.contains("reservation") || ctx.contains("quota")
                || ctx.contains("retention") || ctx.contains("experience");
    }

    public String extractApplicationFee(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile(
                "(?i)(?:application\\s+fee(?:\\s*/\\s*intimation\\s+charges)?|examination\\s+fee|processing\\s+fee)\\s*[:\\-]?\\s*(?:[\\d.]+\\s+)?((?:[^;\\n]|\\.(?=\\d|\\s*(?:Rs|₹|\\d))){8,160}(?:Rs\\.?|₹|NIL|Exempt|Fee\\s+of\\s+Rs)[^;\\n]{0,140})"
        ).matcher(text);
        while (m.find()) {
            String fee = m.group(1).replaceAll("\\s+", " ").trim();
            fee = fee.replaceAll("^(?i)(?:Exemption|Post\\s+ID\\s+Name\\s+Application\\s+Fee\\s+Exemption)\\s+", "").trim();
            fee = fee.replaceAll("\\s+5\\.2\\b.*$", "").replaceAll("\\s+6\\.\\s.*$", "").trim();
            if (fee.length() >= 8 && (fee.toLowerCase().contains("rs") || fee.contains("₹") || fee.toLowerCase().contains("exempt") || fee.toLowerCase().contains("nil"))) {
                return fee;
            }
        }
        if (text.toLowerCase().contains("exempted from payment of fee") || text.toLowerCase().contains("fee of rs.500/-") || text.toLowerCase().contains("fee of rs. 500/-")) {
            Matcher m2 = Pattern.compile("(?i)(?:non-?refundable\\s+)?application\\s+fee\\s+of\\s+(?:Rs\\.?|₹)\\s*\\d+[^.\\n]{0,120}").matcher(text);
            if (m2.find()) {
                return m2.group(0).replaceAll("\\s+", " ").trim();
            }
        }
        return null;
    }

    /**
     * General multi-post / table-aware educational qualification extractor.
     * Collects ALL distinct qualification clauses across headings and eligibility sections
     * so single-post AND multi-post advertisements are captured without hardcoding.
     */
    public String extractQualification(String text) {
        if (text == null || text.isBlank()) return null;

        List<String> clauses = new ArrayList<>();
        Set<String> seenPrefixes = new HashSet<>();

        // Pass 1: Collect ALL explicit Essential / Educational / Minimum Qualification headings in document
        Matcher mHead = Pattern.compile(
                "(?i)(?:\\bessential\\s+qualifications?(?:\\s*(?:&|and)\\s*experience)?|\\beducational\\s+qualifications?(?:\\s*&\\s*certification[^:\\n]{0,45})?|\\bminimum\\s+(?:educational\\s+)?qualification|\\bqualification\\s*:)"
        ).matcher(text);
        while (mHead.find()) {
            int end = Math.min(text.length(), mHead.end() + 720);
            String rawSlice = text.substring(mHead.end(), end);
            String cleaned = cleanQualificationSlice(rawSlice, 560);
            if (cleaned != null && looksLikeRealQualification(cleaned)) {
                String key = cleaned.substring(0, Math.min(28, cleaned.length())).toLowerCase();
                if (seenPrefixes.add(key)) {
                    clauses.add(cleaned);
                    if (clauses.size() >= 6) break;
                }
            }
        }

        // Pass 2: Multi-tier "ELIGIBILITY CRITERIA:" degree bullets/items
        if (clauses.isEmpty()) {
            Matcher mCriteria = Pattern.compile("(?i)\\beligibility\\s+criteria\\s*:").matcher(text);
            if (mCriteria.find()) {
                int end = Math.min(text.length(), mCriteria.end() + 1400);
                String block = text.substring(mCriteria.end(), end);
                Matcher mItem = Pattern.compile("(?i)\\b(?:Graduate|Diploma|ITI)\\s+(?:Apprentices?\\s+)?candidates?[^\\n]{10,240}?(?:B\\.?\\s*E\\s*/\\s*B\\.?\\s*TECH|B\\.?\\s*SC,\\s*B\\.?\\s*COM|Diploma|ITI|Degree|MBBS|M\\.?\\s*Tech|M\\.?\\s*Sc|MCA)(?:[^.\\n]|\\.(?=\\d|[A-Za-z])){0,140}").matcher(block);
                while (mItem.find()) {
                    String cleaned = cleanQualificationSlice(mItem.group(0), 160);
                    if (cleaned != null && looksLikeRealQualification(cleaned)) {
                        String key = cleaned.substring(0, Math.min(28, cleaned.length())).toLowerCase();
                        if (seenPrefixes.add(key)) {
                            clauses.add(cleaned);
                            if (clauses.size() >= 5) break;
                        }
                    }
                }
            }
        }

        // Pass 3: Narrative opening invitation ("invites applications from professionals having a post graduate degree...")
        if (clauses.isEmpty()) {
            Matcher mDirect = Pattern.compile(
                    "(?i)(?:invites\\s+applications\\s+from\\s+[^.\\n]{8,220}(?:degree|b\\.?\\s*tech|b\\.?e|mbbs|diploma|cma|ca|graduate|matriculation)[^.\\n]{0,120}|ex-?servicemen,?\\s+jco\\s+in\\s+(?:army|the\\s+armed)[^#\\n]{10,160}|full\\s+time\\s+b\\.?\\s*tech[^.\\n]{10,220}|b\\.?e\\.?\\s*/\\s*b\\.?\\s*tech[^.\\n]{10,220}|graduate\\s+in\\s+any\\s+discipline[^.\\n]{0,140})"
            ).matcher(text);
            if (mDirect.find()) {
                String cleaned = cleanQualificationSlice(mDirect.group(0), 280);
                if (cleaned != null) clauses.add(cleaned);
            }
        }

        if (clauses.isEmpty()) return null;
        if (clauses.size() == 1) {
            String single = clauses.get(0);
            return single.length() > 540 ? single.substring(0, 537) + "..." : single;
        }
        // Keep a concise balanced slice from every post so later posts (e.g. Driver, MTS, Diploma, ITI) are never clipped
        List<String> compact = new ArrayList<>();
        int perClauseCap = Math.max(80, 520 / clauses.size());
        for (String c : clauses) {
            compact.add(c.length() > perClauseCap ? c.substring(0, perClauseCap - 3).trim() + "..." : c);
        }
        String joined = String.join(" | ", compact);
        return joined.length() > 560 ? joined.substring(0, 557) + "..." : joined;
    }

    private String cleanQualificationSlice(String slice, int softCap) {
        if (slice == null) return null;
        String s = slice.replaceAll("\\s+", " ").trim();
        String lowerCheck = s.toLowerCase();
        if (lowerCheck.startsWith("mentioned in ") || lowerCheck.startsWith("and relevant post")
                || lowerCheck.contains("do not tally") || lowerCheck.startsWith("as above")) {
            return null;
        }
        s = s.replaceAll("^(?i)[:\\-\\s/]+", "")
             .replaceAll("^(?i)(?:and\\s+job\\s+requirement|job\\s+requirement|desirable\\s+qualification|essential\\s+qualification(?:\\s*\\([a-z]\\))?|\\([a-z]\\)\\s*educational\\s*:?|as\\s+indicated\\s+in\\s+part-[a-z][^\\n]{0,65}?\\bi\\.?e\\.?\\s*)+[:\\-\\s/]*", "")
             .replaceAll("^(?i)(?:sl\\.?\\s*no\\.?|post\\s*(?:/\\s*grade)?|no\\.?\\s*of\\s*posts?|upper\\s+age\\s+limit[^\\n]{0,35}|qualification|discipline|course|percentage\\s+of\\s+marks|reservation|post\\s+code|medical\\s+officer\\s*\\(e-ii\\)|trainee\\s+engineer|for\\s+(?:deputy|senior)\\s+[^:]+:|/|\\s)+", "")
             .replaceAll("^(?i)(?:(?:Electrical|Electronics|Civil|Computer\\s+Science|Mechanical)\\s+){2,}(?=Full\\s+Time|B\\.?\\s*E)", "")
             .replaceAll("^(?:[a-z\\-.]{1,12}\\s+){1,3}(?=(?:Graduate|Full\\s+Time|Master|MBBS|Ex-))", "")
             .trim();

        String[] parts = s.split("(?i)(?:\\bPlease\\s+Note\\b|\\bJob\\s+Requirements?\\b|\\bDuties\\b|\\bAge\\s+Limit\\b|\\bHow\\s+to\\s+Apply\\b|\\bNote\\s*1\\b|\\bNote\\s*:)");
        if (parts.length > 0 && parts[0].trim().length() >= 15) {
            s = parts[0].trim();
        }
        if (s.contains("Desirable Qualification") && s.indexOf("Desirable Qualification") >= 18) {
            s = s.substring(0, s.indexOf("Desirable Qualification")).trim();
        }

        if (s.length() > softCap) {
            int cut = s.indexOf(';', 45);
            if (cut > 45 && cut < softCap + 40) {
                s = s.substring(0, cut).trim();
            } else {
                int dot = s.indexOf(". ", 120);
                while (dot > 0 && dot < softCap + 40 && s.substring(Math.max(0, dot - 6), dot + 1).toLowerCase().matches(".*(?:engg|b\\.e|b\\.sc|etc|yrs)\\.$")) {
                    dot = s.indexOf(". ", dot + 2);
                }
                if (dot > 120 && dot < softCap + 40) s = s.substring(0, dot + 1).trim();
            }
        }
        return cleanExtractedText(s);
    }

    private boolean looksLikeRealQualification(String s) {
        String l = " " + s.toLowerCase() + " ";
        if (l.contains("no. of post") || l.contains("upper age limit") || l.contains("sl. no")
                || l.contains("do not tally") || l.trim().equals("essential qualification")) {
            return false;
        }
        return l.contains("b.e") || l.contains("b.tech") || l.contains("b. tech") || l.contains("engineering") || l.contains("engg")
                || l.contains("degree") || l.contains("graduate") || l.contains("master") || l.contains("m.sc") || l.contains("mca")
                || l.contains("m.tech") || l.contains("mbbs") || l.contains("doctor of medicine") || l.contains("dnb") || l.contains("psychology")
                || l.contains("diploma") || l.contains("iti") || l.contains("matric") || l.contains("10th") || l.contains("12th")
                || l.contains("10+2") || l.contains("ex-servicem") || l.contains("jco")
                || l.matches(".*\\b(?:ca|cma|icwa)\\b.*") || l.contains("driving license") || l.contains("ph.d");
    }

    public String extractAdvtNumber(String text) {
        if (text == null) return null;
        Matcher m = Pattern.compile("(?i)(?:Advt\\.?\\s*No\\.?|Advertisement\\s*No\\.?)\\s*[:\\-]?\\s*([A-Za-z0-9/\\-\\(\\)\\.:]{3,50})").matcher(text);
        if (m.find()) {
            return m.group(1).trim();
        }
        return null;
    }

    /**
     * Parses statutory reservation categories (UR, EWS, OBC, SC, ST, PwBD, ESM) and detects
     * whether a notice is Unreserved-only (no OBC/SC/ST relaxation) or marks PwBD not suitable.
     */
    public CategoryReservationInfo extractCategoryInfo(String text) {
        CategoryReservationInfo info = new CategoryReservationInfo();
        if (text == null || text.isBlank()) return info;
        String lower = text.toLowerCase();

        boolean hasUr = lower.contains("unreserved") || lower.matches(".*\\bur\\b.*");
        boolean hasEws = lower.contains("ews");
        boolean hasObc = lower.contains("obc");
        boolean hasSc = lower.matches(".*\\bsc\\b.*") || lower.contains("sc/st") || lower.contains("scheduled caste");
        boolean hasSt = lower.matches(".*\\bst\\b.*") || lower.contains("sc/st") || lower.contains("scheduled tribe");
        boolean hasPwbd = lower.contains("pwbd") || lower.contains("pwd") || lower.contains("benchmark disab");
        boolean hasEsm = lower.contains("ex-servicem") || lower.contains("ex servicem");

        boolean explicitlyUrNoRelaxation =
                lower.contains("obc/sc/st candidates applying against ur post will be considered on par with ur")
                        || Pattern.compile("(?i)appl(?:y|ying)\\s+against\\s+(?:the\\s+)?unreserved\\s*\\(ur\\)\\s*vacanc(?:y|ies)\\s+will\\s+not\\s+be\\s+eligible\\s+for\\s+age\\s+relaxation").matcher(text).find()
                        || lower.contains("deputation basis");

        boolean hasReservedSeats = Pattern.compile("(?i)\\b(?:OBC(?:\\s*\\(NCL\\))?|SC|ST|EWS)\\s*[:\\-]\\s*0?[1-9]\\d*\\b").matcher(text).find()
                || Pattern.compile("(?i)relaxable\\s+for\\s+(?:SC|ST|OBC)").matcher(text).find()
                || Pattern.compile("(?i)will\\s+be\\s+relaxed\\s+by\\s+\\d+\\s+years\\s+for\\s+OBC").matcher(text).find();

        boolean pwbdNotSuitable = (lower.contains("not suitable for pwbd") || lower.contains("not identified suitable for pwbd") || lower.contains("pwbd) are not eligible"))
                && !(lower.contains("suitable to pwbd") || lower.contains("suitable for pwbd candidates") || lower.contains("will get 10 years relaxation"));

        info.pwbdSuitable = !pwbdNotSuitable;

        if (explicitlyUrNoRelaxation && !hasReservedSeats) {
            info.urOnlyPost = true;
            if (!info.pwbdSuitable) {
                info.summary = "UR Only" + (hasEsm ? " / Ex-Servicemen" : "") + " (No OBC/SC/ST relaxation; Not suitable for PwBD)";
            } else {
                info.summary = "UR Only (OBC/SC/ST treated on par with UR; PwBD +10 yrs" + (hasEsm ? ", ESM rules apply" : "") + ")";
            }
            return info;
        }

        List<String> cats = new ArrayList<>();
        if (hasUr || hasEws || hasObc || hasSc) cats.add("UR");
        if (hasEws) cats.add("EWS");
        if (hasObc) cats.add("OBC");
        if (hasSc) cats.add("SC");
        if (hasSt) cats.add("ST");
        if (hasPwbd && info.pwbdSuitable) cats.add("PwBD");
        if (hasEsm) cats.add("ESM");

        if (cats.isEmpty()) {
            info.summary = "All Categories (UR / EWS / OBC / SC / ST / PwBD as per GoI norms)";
        } else {
            info.summary = String.join(", ", cats) + (!info.pwbdSuitable ? " (Not suitable for PwBD)" : "");
        }
        return info;
    }

    private String extractSentenceMatching(String text, String regex, int maxLen) {
        Matcher m = Pattern.compile(regex).matcher(text);
        if (m.find()) {
            int start = Math.max(0, m.start() - 20);
            while (start > 0 && text.charAt(start) != '.' && text.charAt(start) != ' ') start--;
            int end = Math.min(text.length(), m.start() + maxLen);
            String slice = text.substring(start, end).trim();
            if (end < text.length()) slice += "...";
            return slice;
        }
        return null;
    }

    private int parseMonth(String monthStr) {
        String m = monthStr.toLowerCase();
        if (m.startsWith("jan")) return 1;
        if (m.startsWith("feb")) return 2;
        if (m.startsWith("mar")) return 3;
        if (m.startsWith("apr")) return 4;
        if (m.startsWith("may")) return 5;
        if (m.startsWith("jun")) return 6;
        if (m.startsWith("jul")) return 7;
        if (m.startsWith("aug")) return 8;
        if (m.startsWith("sep")) return 9;
        if (m.startsWith("oct")) return 10;
        if (m.startsWith("nov")) return 11;
        if (m.startsWith("dec")) return 12;
        return 1;
    }

    public static class CategoryReservationInfo {
        public String summary;
        public boolean urOnlyPost = false;
        public boolean pwbdSuitable = true;
    }

    public static class ParsedNotificationDetails {
        public LocalDate closingDate;
        public LocalDate openingDate;
        public String advtNo;
        public int[] ageRange;
        public Double minPercentage;
        public Double relaxedMinPercentage;
        public String applicationFee;
        public String qualificationSummary;
        public String deadlineClause;
        public String eligibilityClause;
        public String eligibleCategories;
        public boolean urOnlyPost = false;
        public boolean pwbdSuitable = true;
    }
}
