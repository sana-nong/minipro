package com.sit.govopp;

import com.sit.govopp.dto.EligibilityCheckDto;
import com.sit.govopp.entity.Opportunity;
import com.sit.govopp.entity.OpportunityCategory;
import com.sit.govopp.repository.GovernmentSourceRepository;
import com.sit.govopp.repository.OpportunityRepository;
import com.sit.govopp.service.EmailNotificationService;
import com.sit.govopp.service.PdfExtractionService;
import com.sit.govopp.service.PdfExtractionService.ParsedNotificationDetails;
import com.sit.govopp.service.SearchFilterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class GeneralParserAndValidatorTest {

    private final PdfExtractionService parser = new PdfExtractionService();

    @Test
    void parsesFutureUnseenMultiPostPdfAndEnforcesAllCriteria() {
        String futurePdf = """
                NATIONAL AEROSPACE AGENCY (NAA)
                Advt. No. NAA/RECT/2027/09
                Applications are invited from eligible Indian nationals.
                1. Essential Qualification:
                   (a) Scientist Grade-C: Full Time B.E./B.Tech in Aerospace or Mechanical Engineering with First Class.
                   Upper Age Limit: 35 years for UR.
                2. Essential Qualification:
                   (b) Technical Assistant: 3 Years Diploma in Electronics Engineering with minimum 60% marks.
                   Upper Age Limit: 28 years for UR.
                Reservation: UR-05, OBC-02, SC-01, PwBD-01.
                Application Fee: Rs. 300/- (SC/ST/PwBD/Women Exempted).
                Last date for submission of online application is extended up to 25.08.2027.
                """;

        ParsedNotificationDetails details = parser.parseDetails(futurePdf);
        assertEquals(LocalDate.of(2027, 8, 25), details.closingDate);
        assertNotNull(details.ageRange);
        assertEquals(35, details.ageRange[1]);
        assertEquals(60.0, details.minPercentage);
        assertFalse(details.urOnlyPost);
        assertTrue(details.pwbdSuitable);
        assertNotNull(details.qualificationSummary);
        assertTrue(details.qualificationSummary.toLowerCase().contains("mechanical"));
        assertTrue(details.qualificationSummary.toLowerCase().contains("diploma"));

        Opportunity opp = buildOppFromParsed(100L, "NAA Future Recruitment 2027", details);
        SearchFilterService validator = proxyValidatorWith(opp);

        assertTrue(check(validator, 100L, "B.Tech in Mechanical Engineering", 30, 72.0, "General").isEligible());
        assertFalse(check(validator, 100L, "B.Tech in Civil Engineering", 30, 72.0, "General").isEligible());
        assertFalse(check(validator, 100L, "B.Tech in Mechanical Engineering", 38, 72.0, "General").isEligible());
        assertTrue(check(validator, 100L, "B.Tech in Mechanical Engineering", 38, 72.0, "SC").isEligible());
        assertFalse(check(validator, 100L, "B.Tech in Mechanical Engineering", 30, 54.0, "General").isEligible());
        assertTrue(check(validator, 100L, "Diploma in Electronics Engineering", 26, 65.0, "General").isEligible());
    }

    @Test
    void parsesFutureUnreservedAndPwbdRestrictedPdf() {
        String futureUrPdf = """
                BILINGUAL GOVT NOTICE / Advt. No. DEF/SEC/2027
                Essential Qualification:
                Ex-servicemen JCO in Armed Forces with 5 years security experience.
                Upper age limit: Maximum age shall not exceed 30 years.
                Reservation: 01 Post [Unreserved]. SC/ST/OBC candidates who apply against the unreserved (UR) vacancy will not be eligible for age relaxation.
                Persons with benchmark disabilities (PwBD) are not eligible for this post as the job is not suitable for PwBD categories.
                Last date of receipt of application: 15-09-2027.
                """;

        ParsedNotificationDetails details = parser.parseDetails(futureUrPdf);
        assertEquals(LocalDate.of(2027, 9, 15), details.closingDate);
        assertEquals(30, details.ageRange[1]);
        assertTrue(details.urOnlyPost);
        assertFalse(details.pwbdSuitable);

        Opportunity opp = buildOppFromParsed(101L, "Security Post 2027", details);
        SearchFilterService validator = proxyValidatorWith(opp);

        assertFalse(check(validator, 101L, "Ex-Servicemen JCO", 32, 60.0, "OBC").isEligible());
        assertFalse(check(validator, 101L, "Ex-Servicemen JCO", 28, 60.0, "PwD").isEligible());
        assertFalse(check(validator, 101L, "B.Tech Computer Science", 28, 80.0, "General").isEligible());
        assertTrue(check(validator, 101L, "Ex-Servicemen JCO", 28, 60.0, "General").isEligible());
    }

    @Test
    @SuppressWarnings("unchecked")
    void emailServiceHandlesConfigurationAndSafeValidation() {
        ObjectProvider<org.springframework.mail.javamail.JavaMailSender> emptyProvider =
                (ObjectProvider<org.springframework.mail.javamail.JavaMailSender>) Proxy.newProxyInstance(
                        ObjectProvider.class.getClassLoader(),
                        new Class<?>[]{ObjectProvider.class},
                        (p, m, a) -> null
                );
        EmailNotificationService emailSvc = new EmailNotificationService(emptyProvider);
        assertFalse(emailSvc.isConfigured());
        Map<String, Object> noConfig = emailSvc.sendDigestHtmlEmail("student@sit.ac.in", Map.of("generatedAt", "2026-12-08", "urgentOpportunities", List.of()));
        assertEquals(false, noConfig.get("sent"));
        assertEquals(false, noConfig.get("configured"));

        emailSvc.configureRuntimeSmtp("smtp.gmail.com", 587, "demo@gmail.com", "abcd efgh ijkl mnop");
        assertTrue(emailSvc.isConfigured());
        Map<String, Object> status = emailSvc.getStatus();
        assertEquals(true, status.get("configured"));
        assertEquals("demo@gmail.com", status.get("senderEmail"));
        assertNull(status.get("password"));
    }

    private Opportunity buildOppFromParsed(Long id, String title, ParsedNotificationDetails d) {
        Opportunity o = new Opportunity();
        o.setId(id);
        o.setTitle(title);
        o.setOrganization("Test Agency");
        o.setCategory(OpportunityCategory.RECRUITMENT);
        o.setQualification(d.qualificationSummary);
        o.setLocation("All India");
        o.setOfficialUrl("https://example.gov.in");
        o.setSourceAgency("TEST");
        o.setMinAge(d.ageRange != null ? d.ageRange[0] : null);
        o.setMaxAge(d.ageRange != null ? d.ageRange[1] : null);
        o.setMinPercentage(d.minPercentage);
        o.setRelaxedMinPercentage(d.relaxedMinPercentage);
        o.setEligibleCategories(d.eligibleCategories);
        o.setUrOnlyPost(d.urOnlyPost);
        o.setPwbdSuitable(d.pwbdSuitable);
        o.setDeadline(d.closingDate != null ? d.closingDate : LocalDate.now().plusDays(15));
        return o;
    }

    private SearchFilterService proxyValidatorWith(Opportunity opp) {
        OpportunityRepository oppRepo = (OpportunityRepository) Proxy.newProxyInstance(
                OpportunityRepository.class.getClassLoader(),
                new Class<?>[]{OpportunityRepository.class},
                (proxy, method, args) -> "findById".equals(method.getName()) ? Optional.of(opp) : null
        );
        GovernmentSourceRepository srcRepo = (GovernmentSourceRepository) Proxy.newProxyInstance(
                GovernmentSourceRepository.class.getClassLoader(),
                new Class<?>[]{GovernmentSourceRepository.class},
                (proxy, method, args) -> 0L
        );
        return new SearchFilterService(oppRepo, srcRepo);
    }

    private EligibilityCheckDto.Result check(SearchFilterService svc, Long id, String qual, int age, double pct, String cat) {
        EligibilityCheckDto dto = new EligibilityCheckDto();
        dto.setQualification(qual);
        dto.setAge(age);
        dto.setPercentage(pct);
        dto.setCategory(cat);
        return svc.evaluateEligibility(id, dto);
    }
}
