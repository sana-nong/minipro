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
 * Extracts real statutory details (deadlines, qualifications, age limits, fees, and verbatim clauses)
 * directly from official Government Notification PDFs using Apache PDFBox.
 */
@Service
public class PdfExtractionService {

    private static final Logger log = LoggerFactory.getLogger(PdfExtractionService.class);
    private static final int MAX_PDF_BYTES = 8 * 1024 * 1024; // 8 MB cap per PDF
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
                stripper.setEndPage(Math.min(6, document.getNumberOfPages()));
                String raw = stripper.getText(document);
                String normalized = raw == null ? "" : raw.replaceAll("[ \\t\\r]+", " ").replaceAll("\\n{2,}", "\n").trim();
                pdfTextCache.put(pdfUrl, normalized);
                log.info("PDFBox extracted {} chars from official PDF: {}", normalized.length(), pdfUrl);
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
        conn.setReadTimeout(12000);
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

        String flat = text.replaceAll("\\s+", " ").trim();
        d.closingDate = extractClosingDate(flat);
        d.openingDate = extractOpeningDate(flat);
        d.advtNo = extractAdvtNumber(flat);
        d.ageRange = extractAgeRange(flat);
        d.minPercentage = extractMinPercentage(flat);
        d.applicationFee = extractApplicationFee(flat);
        d.qualificationSummary = cleanExtractedText(extractQualification(flat));
        d.deadlineClause = cleanExtractedText(extractSentenceMatching(flat,
                "(?i)(last\\s+date|closing\\s+date|closing\\s+of\\s+on-?line|extended\\s+(?:till|upto|up\\s+to)|submission\\s+of\\s+(?:online\\s+)?application|applications?\\s+(?:may|shall|will)\\s+be\\s+(?:submitted|accepted|received))",
                340));
        d.eligibilityClause = cleanExtractedText(extractSentenceMatching(flat,
                "(?i)(essential\\s+qualification|educational\\s+qualification|minimum\\s+qualification|eligibility\\s+criteria|candidates?\\s+must\\s+(?:possess|hold|have\\s+passed))",
                380));
        return d;
    }

    private String cleanExtractedText(String s) {
        if (s == null) return null;
        // Strip non-printable/garbled OCR symbol noise while preserving standard English, INR symbol, and punctuation
        String cleaned = s.replaceAll("[^\\x20-\\x7E₹–—•]", " ")
                .replaceAll("[~^`*_]{2,}", " ")
                .replaceAll("\\s+", " ")
                .replaceAll("^[,;:.\\-&\\s]+", "")
                .trim();
        if (cleaned.length() < 12) return null;
        // Reject OCR-garbled Hindi lines where many weird punctuation/tilde fragments remain
        long weirdCount = cleaned.chars().filter(c -> c == '~' || c == '^' || c == '\\' || c == '|' || c == '}').count();
        if (weirdCount > 3 || (cleaned.contains("~") && cleaned.contains("@"))) return null;
        return cleaned;
    }

    public LocalDate extractClosingDate(String text) {
        if (text == null || text.isBlank()) return null;
        // 1. Contextual match near closing/last date keywords (wider window to catch "is 23:59 hrs on 17.12.2026")
        Pattern ctx = Pattern.compile(
                "(?i)(?:last\\s+date(?:\\s+for\\s+[^:.;]{0,60})?|closing\\s+date(?:\\s+for\\s+[^:.;]{0,65})?|extended\\s+(?:till|upto|up\\s+to)|on\\s+or\\s+before|closes\\s+on|upto|up\\s+to)\\s*[:\\-]?\\s*(?:is\\s+)?([^.;\\n]{5,120})");
        Matcher m = ctx.matcher(text);
        List<LocalDate> contextualDates = new ArrayList<>();
        while (m.find()) {
            List<LocalDate> found = parseAllDates(m.group(1));
            contextualDates.addAll(found);
        }
        LocalDate today = LocalDate.now();
        for (LocalDate d : contextualDates) {
            if (!d.isBefore(today.minusMonths(6))) {
                return d;
            }
        }
        if (!contextualDates.isEmpty()) {
            return contextualDates.get(contextualDates.size() - 1);
        }
        return null;
    }

    public LocalDate extractOpeningDate(String text) {
        if (text == null || text.isBlank()) return null;
        Pattern ctx = Pattern.compile(
                "(?i)(?:opening\\s+date|commencement\\s+of\\s+on-?line|dated|published\\s+on|date\\s+of\\s+(?:publication|advertisement))\\s*[:\\-]?\\s*([^.;\\n]{5,60})");
        Matcher m = ctx.matcher(text);
        if (m.find()) {
            List<LocalDate> found = parseAllDates(m.group(1));
            if (!found.isEmpty()) return found.get(0);
        }
        return null;
    }

    public List<LocalDate> parseAllDates(String text) {
        List<LocalDate> dates = new ArrayList<>();
        if (text == null) return dates;

        // DD.MM.YYYY / DD-MM-YYYY / DD/MM/YYYY
        Pattern p1 = Pattern.compile("\\b(\\d{1,2})[./-](\\d{1,2})[./-](20\\d{2})\\b");
        Matcher m1 = p1.matcher(text);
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

        // DD Month YYYY (12 December 2026 / 12th Dec, 2026 / 10-Apr-2026)
        Pattern p2 = Pattern.compile("(?i)\\b(\\d{1,2})(?:st|nd|rd|th)?(?:[\\s-]+|\\s+of\\s+)(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*[.,\\s-]+(20\\d{2})\\b");
        Matcher m2 = p2.matcher(text);
        while (m2.find()) {
            try {
                int day = Integer.parseInt(m2.group(1));
                int month = parseMonth(m2.group(2));
                int year = Integer.parseInt(m2.group(3));
                dates.add(LocalDate.of(year, month, day));
            } catch (Exception ignored) {}
        }

        // Month DD, YYYY (October 26, 2026)
        Pattern p3 = Pattern.compile("(?i)\\b(Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?\\s+(\\d{1,2})(?:st|nd|rd|th)?[,\\s]+(20\\d{2})\\b");
        Matcher m3 = p3.matcher(text);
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
        String head = text.length() > 12000 ? text.substring(0, 12000) : text;

        // 1. Explicit range: "between 18 and 28 years" / "age limit: 21-35 years"
        Pattern pRange = Pattern.compile("(?i)(?:age\\s*(?:limit)?\\s*[:\\-]?\\s*|between\\s+)(\\d{2})\\s*(?:to|\\-|and)\\s*(\\d{2})\\s*(?:years?|yrs?)");
        Matcher mRange = pRange.matcher(head);
        if (mRange.find()) {
            int min = Integer.parseInt(mRange.group(1));
            int max = Integer.parseInt(mRange.group(2));
            if (min >= 16 && max <= 65 && min < max) {
                return new int[]{min, max};
            }
        }

        List<Integer> detectedUpperLimits = new ArrayList<>();

        // 2. Narrative patterns:
        //    "shall not exceed 25 years", "should not be more than 29 years",
        //    "upper age limit ... is 32 years", "AGE: 40 years for UR", "Maximum 25 Years"
        Pattern pNarrative = Pattern.compile(
                "(?i)(?:(?:upper|maximum|max\\.?)\\s+age\\s*(?:limit)?[^.\\n]{0,65}?(?:is|are|:|\\-|exceed|than)?\\s*|shall\\s+not\\s+exceed\\s+|should\\s+not\\s+be\\s+more\\s+than\\s+|not\\s+exceeding\\s+|\\bage\\s*[:\\-]\\s*|\\bmaximum\\s+)(\\d{2})\\s*(?:years?|yrs?)\\b");
        Matcher mNar = pNarrative.matcher(head);
        while (mNar.find()) {
            String ctx = head.substring(Math.max(0, mNar.start() - 35), Math.min(head.length(), mNar.end() + 25)).toLowerCase();
            if (isNonAgeLimitContext(ctx)) continue;
            int age = Integer.parseInt(mNar.group(1));
            if (age >= 21 && age <= 62) {
                detectedUpperLimits.add(age);
            }
        }

        // 3. Table-formatted age limits (e.g., "Upper age limit as on 01.11.2026 ... 36 years" or "28 ??? / Years")
        Pattern pTableHeader = Pattern.compile("(?i)(?:upper\\s+age\\s+limit|maximum\\s+age)");
        Matcher mHeader = pTableHeader.matcher(head);
        if (mHeader.find()) {
            int windowEnd = Math.min(head.length(), mHeader.end() + 900);
            String tableSlice = head.substring(mHeader.end(), windowEnd);
            Pattern pCellAge = Pattern.compile("(?i)\\b(\\d{2})\\s*(?:[^\\d\\s]{1,15}\\s*/\\s*)?(?:years?|yrs?)\\b");
            Matcher mCell = pCellAge.matcher(tableSlice);
            while (mCell.find()) {
                String cellCtx = tableSlice.substring(Math.max(0, mCell.start() - 40), Math.min(tableSlice.length(), mCell.end() + 45)).toLowerCase();
                if (isNonAgeLimitContext(cellCtx) || cellCtx.contains("reserved for") || cellCtx.contains("obc") || cellCtx.contains("sc/")) {
                    continue;
                }
                int age = Integer.parseInt(mCell.group(1));
                if (age >= 21 && age <= 62) {
                    detectedUpperLimits.add(age);
                }
            }
        }

        if (!detectedUpperLimits.isEmpty()) {
            int maxUpper = Collections.max(detectedUpperLimits);
            return new int[]{18, maxUpper};
        }
        return null;
    }

    private boolean isNonAgeLimitContext(String lowerCtx) {
        return lowerCtx.contains("relax") || lowerCtx.contains("experience")
                || lowerCtx.contains("tenure") || lowerCtx.contains("service")
                || lowerCtx.contains("extend") || lowerCtx.contains("period")
                || lowerCtx.contains("retire") || lowerCtx.contains("bond");
    }

    public Double extractMinPercentage(String text) {
        if (text == null) return null;
        Pattern p = Pattern.compile("(?i)(?:minimum|aggregate|at\\s+least|not\\s+less\\s+than)\\s+(\\d{2}(?:\\.\\d)?)\\s*%\\s*(?:marks|aggregate)?([^.\\n]{0,40})");
        Matcher m = p.matcher(text);
        while (m.find()) {
            String trailing = m.group(2) != null ? m.group(2).toLowerCase() : "";
            if (trailing.contains("disab") || trailing.contains("pwbd") || trailing.contains("pwd") || trailing.contains("bench")) {
                continue;
            }
            double val = Double.parseDouble(m.group(1));
            if (val >= 45.0 && val <= 90.0) return val;
        }
        return null;
    }

    public String extractApplicationFee(String text) {
        if (text == null) return null;
        Pattern p = Pattern.compile("(?i)(?:application\\s+fee|examination\\s+fee|processing\\s+fee)\\s*[:\\-]?\\s*([^.\\n]{8,140}(?:Rs\\.?|₹|NIL|Exempt|Fee)[^.\\n]{0,120})");
        Matcher m = p.matcher(text);
        if (m.find()) {
            String fee = m.group(1).replaceAll("\\s+", " ").trim();
            if (fee.length() > 200) fee = fee.substring(0, 197) + "...";
            return fee;
        }
        return null;
    }

    public String extractQualification(String text) {
        if (text == null) return null;
        Pattern p = Pattern.compile("(?i)(?:essential\\s+qualification|educational\\s+qualification|qualification\\s*:|minimum\\s+qualification)\\s*[:\\-]?\\s*([^\\n]{15,320})");
        Matcher m = p.matcher(text);
        if (m.find()) {
            String q = m.group(1).replaceAll("\\s+", " ").trim();
            if (q.length() > 320) q = q.substring(0, 317) + "...";
            return q;
        }
        return null;
    }

    public String extractAdvtNumber(String text) {
        if (text == null) return null;
        Pattern p = Pattern.compile("(?i)(?:Advt\\.?\\s*No\\.?|Advertisement\\s*No\\.?)\\s*[:\\-]?\\s*([A-Za-z0-9/\\-\\(\\)\\.:]{3,50})");
        Matcher m = p.matcher(text);
        if (m.find()) {
            return m.group(1).trim();
        }
        return null;
    }

    private String extractSentenceMatching(String text, String regex, int maxLen) {
        Pattern p = Pattern.compile(regex);
        Matcher m = p.matcher(text);
        if (m.find()) {
            int start = Math.max(0, m.start() - 20);
            // Align to sentence or whitespace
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

    public static class ParsedNotificationDetails {
        public LocalDate closingDate;
        public LocalDate openingDate;
        public String advtNo;
        public int[] ageRange;
        public Double minPercentage;
        public String applicationFee;
        public String qualificationSummary;
        public String deadlineClause;
        public String eligibilityClause;
    }
}
