package com.sit.govopp.service;

import com.sit.govopp.dto.EligibilityCheckDto;
import com.sit.govopp.dto.OpportunityFilterDto;
import com.sit.govopp.dto.RecommendationRequestDto;
import com.sit.govopp.dto.RecommendationResultDto;
import com.sit.govopp.dto.StatsSummaryDto;
import com.sit.govopp.entity.Opportunity;
import com.sit.govopp.entity.OpportunityCategory;
import com.sit.govopp.entity.OpportunityStatus;
import com.sit.govopp.repository.GovernmentSourceRepository;
import com.sit.govopp.repository.OpportunityRepository;
import jakarta.persistence.criteria.Predicate;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.util.*;

@Service
public class SearchFilterService {

    private final OpportunityRepository opportunityRepository;
    private final GovernmentSourceRepository sourceRepository;

    public SearchFilterService(OpportunityRepository opportunityRepository,
                               GovernmentSourceRepository sourceRepository) {
        this.opportunityRepository = opportunityRepository;
        this.sourceRepository = sourceRepository;
    }

    /**
     * Search and Filter opportunities matching dynamic user criteria (Objective 2)
     */
    @Transactional(readOnly = true)
    public List<Opportunity> searchAndFilter(OpportunityFilterDto filter) {
        Specification<Opportunity> spec = buildSpecification(filter);
        Sort sort = buildSort(filter);
        List<Opportunity> results = opportunityRepository.findAll(spec, sort);
        results.forEach(Opportunity::refreshStatus);
        return results;
    }

    private Specification<Opportunity> buildSpecification(OpportunityFilterDto filter) {
        return (root, query, cb) -> {
            List<Predicate> predicates = new ArrayList<>();

            if (filter.getQuery() != null && !filter.getQuery().trim().isEmpty()) {
                String searchPattern = "%" + filter.getQuery().trim().toLowerCase() + "%";
                Predicate titlePred = cb.like(cb.lower(root.get("title")), searchPattern);
                Predicate orgPred = cb.like(cb.lower(root.get("organization")), searchPattern);
                Predicate agencyPred = cb.like(cb.lower(root.get("sourceAgency")), searchPattern);
                Predicate descPred = cb.like(cb.lower(root.get("description")), searchPattern);
                Predicate qualPred = cb.like(cb.lower(root.get("qualification")), searchPattern);
                Predicate fieldPred = cb.like(cb.lower(root.get("field")), searchPattern);
                Predicate refPred = cb.like(cb.lower(root.get("notificationReference")), searchPattern);
                Predicate portalPred = cb.like(cb.lower(root.get("portalName")), searchPattern);

                predicates.add(cb.or(titlePred, orgPred, agencyPred, descPred, qualPred, fieldPred, refPred, portalPred));
            }

            if (filter.getCategory() != null) {
                predicates.add(cb.equal(root.get("category"), filter.getCategory()));
            }

            if (filter.getStatus() != null) {
                if (filter.getStatus() == OpportunityStatus.ACTIVE) {
                    predicates.add(cb.or(
                            cb.equal(root.get("status"), OpportunityStatus.ACTIVE),
                            cb.equal(root.get("status"), OpportunityStatus.CLOSING_SOON)
                    ));
                    predicates.add(cb.or(
                            cb.equal(root.get("deadlineUndisclosed"), true),
                            cb.greaterThanOrEqualTo(root.get("deadline"), LocalDate.now())
                    ));
                } else if (filter.getStatus() == OpportunityStatus.CLOSING_SOON) {
                    predicates.add(cb.equal(root.get("status"), OpportunityStatus.CLOSING_SOON));
                    predicates.add(cb.greaterThanOrEqualTo(root.get("deadline"), LocalDate.now()));
                } else if (filter.getStatus() == OpportunityStatus.EXPIRED) {
                    predicates.add(cb.or(
                            cb.equal(root.get("status"), OpportunityStatus.EXPIRED),
                            cb.and(
                                    cb.equal(root.get("deadlineUndisclosed"), false),
                                    cb.lessThan(root.get("deadline"), LocalDate.now())
                            )
                    ));
                }
            }

            if (filter.getNewlySynced() != null && filter.getNewlySynced()) {
                predicates.add(cb.equal(root.get("newlySynced"), true));
            }

            if (filter.getLiveOnly() != null && filter.getLiveOnly()) {
                predicates.add(cb.or(
                        cb.equal(root.get("isLiveScraped"), true),
                        cb.like(root.get("uniqueSourceId"), "%LIVE%")
                ));
            }

            if (filter.getQualification() != null && !filter.getQualification().trim().isEmpty()
                    && !"ALL".equalsIgnoreCase(filter.getQualification())) {
                List<String> qualTokens = expandQualificationFilterTokens(filter.getQualification());
                List<Predicate> qPreds = new ArrayList<>();
                for (String tok : qualTokens) {
                    String pat = "%" + tok + "%";
                    qPreds.add(cb.like(cb.lower(root.get("qualification")), pat));
                    qPreds.add(cb.like(cb.lower(root.get("title")), pat));
                }
                predicates.add(cb.or(qPreds.toArray(new Predicate[0])));
            }

            if (filter.getLocation() != null && !filter.getLocation().trim().isEmpty()
                    && !"ALL".equalsIgnoreCase(filter.getLocation())) {
                predicates.add(cb.like(cb.lower(root.get("location")), "%" + filter.getLocation().trim().toLowerCase() + "%"));
            }

            if (filter.getClosingInDays() != null && filter.getClosingInDays() > 0) {
                LocalDate maxDeadline = LocalDate.now().plusDays(filter.getClosingInDays());
                predicates.add(cb.between(root.get("deadline"), LocalDate.now(), maxDeadline));
            }

            if (filter.getMaxAge() != null && filter.getMaxAge() > 0) {
                predicates.add(cb.or(
                        cb.isNull(root.get("maxAge")),
                        cb.greaterThanOrEqualTo(root.get("maxAge"), filter.getMaxAge())
                ));
            }

            if (filter.getUserPercentage() != null && filter.getUserPercentage() > 0) {
                predicates.add(cb.or(
                        cb.isNull(root.get("minPercentage")),
                        cb.lessThanOrEqualTo(root.get("minPercentage"), filter.getUserPercentage())
                ));
            }

            return cb.and(predicates.toArray(new Predicate[0]));
        };
    }

    private List<String> expandQualificationFilterTokens(String qFilter) {
        String lower = qFilter.trim().toLowerCase();
        if (lower.contains("b.tech") || lower.contains("b.e")) {
            return List.of("b.tech", "b. tech", "btech", "b.e.", "be/", "engineering", "b.sc (engg", "b.sc engineering");
        }
        if (lower.contains("master")) {
            return List.of("master", "m.tech", "m.sc", "mca", "mba", "post graduate", "post-graduate", "doctor of medicine", "dnb", "ph.d");
        }
        if (lower.contains("degree")) {
            return List.of("degree", "graduate", "bachelor", "b.e", "b.tech", "b. tech", "b.sc", "b.com", "mbbs", "cma", "ca ");
        }
        if (lower.contains("12th")) {
            return List.of("12th", "10+2", "higher secondary", "intermediate");
        }
        if (lower.contains("diploma")) {
            return List.of("diploma", "iti", "polytechnic", "ncvt", "scvt");
        }
        return List.of(lower);
    }

    private Sort buildSort(OpportunityFilterDto filter) {
        String sortBy = filter.getSortBy() != null ? filter.getSortBy() : "deadline";
        Sort.Direction direction = "DESC".equalsIgnoreCase(filter.getSortDirection())
                ? Sort.Direction.DESC
                : Sort.Direction.ASC;

        if ("live".equalsIgnoreCase(sortBy) || "liveFirst".equalsIgnoreCase(sortBy)) {
            return Sort.by(Sort.Direction.DESC, "isLiveScraped").and(Sort.by(direction, "deadline"));
        } else if ("deadline".equalsIgnoreCase(sortBy)) {
            return Sort.by(direction, "deadline");
        } else if ("createdAt".equalsIgnoreCase(sortBy)) {
            return Sort.by(Sort.Direction.DESC, "createdAt");
        } else if ("title".equalsIgnoreCase(sortBy)) {
            return Sort.by(direction, "title");
        }
        return Sort.by(Sort.Direction.ASC, "deadline");
    }

    /**
     * Compute real-time dashboard analytics
     */
    @Transactional(readOnly = true)
    public StatsSummaryDto getDashboardStats() {
        List<Opportunity> all = opportunityRepository.findAll();
        all.forEach(Opportunity::refreshStatus);

        long total = all.size();
        long active = all.stream().filter(o -> o.getStatus() == OpportunityStatus.ACTIVE).count();
        long closingSoon = all.stream().filter(o -> o.getStatus() == OpportunityStatus.CLOSING_SOON).count();
        long expired = all.stream().filter(o -> o.getStatus() == OpportunityStatus.EXPIRED).count();
        long totalSources = sourceRepository.count();
        long liveScraped = all.stream().filter(o -> Boolean.TRUE.equals(o.getIsLiveScraped()) || (o.getUniqueSourceId() != null && o.getUniqueSourceId().contains("LIVE"))).count();

        Map<String, Long> categoryMap = new HashMap<>();
        for (OpportunityCategory cat : OpportunityCategory.values()) {
            long count = all.stream().filter(o -> o.getCategory() == cat).count();
            categoryMap.put(cat.name(), count);
        }

        Map<String, Long> statusMap = new HashMap<>();
        statusMap.put("ACTIVE", active);
        statusMap.put("CLOSING_SOON", closingSoon);
        statusMap.put("EXPIRED", expired);

        return new StatsSummaryDto(total, active, closingSoon, expired, totalSources, liveScraped, categoryMap, statusMap);
    }

    /**
     * Automatic Candidate-Opportunity Statutory Rule Evaluation (Objective 3)
     */
    public EligibilityCheckDto.Result evaluateEligibility(Long opportunityId, EligibilityCheckDto candidateProfile) {
        Opportunity opp = opportunityRepository.findById(opportunityId)
                .orElseThrow(() -> new IllegalArgumentException("Opportunity not found with ID: " + opportunityId));

        RecommendationRequestDto req = new RecommendationRequestDto();
        req.setQualification(candidateProfile.getQualification());
        req.setAge(candidateProfile.getAge());
        req.setPercentage(candidateProfile.getPercentage());
        req.setReservationCategory(candidateProfile.getCategory());
        RecommendationResultDto evaluated = evaluateSingleOpportunity(opp, req);

        return new EligibilityCheckDto.Result(
                opp.getId(),
                opp.getTitle(),
                evaluated.isEligible(),
                evaluated.getMatchReasons(),
                evaluated.getMismatchReasons()
        );
    }

    /**
     * Objective 3 Full Profile Recommendation Engine
     */
    @Transactional(readOnly = true)
    public List<RecommendationResultDto> recommendOpportunities(RecommendationRequestDto profile) {
        List<Opportunity> all = opportunityRepository.findAll();
        List<RecommendationResultDto> results = new ArrayList<>();

        for (Opportunity opp : all) {
            opp.refreshStatus();
            if (!profile.getIncludeExpired() && opp.getStatus() == OpportunityStatus.EXPIRED) {
                continue;
            }
            results.add(evaluateSingleOpportunity(opp, profile));
        }

        results.sort((a, b) -> {
            int eligCmp = Boolean.compare(b.isEligible(), a.isEligible());
            if (eligCmp != 0) return eligCmp;
            int scoreCmp = Integer.compare(b.getMatchScore(), a.getMatchScore());
            if (scoreCmp != 0) return scoreCmp;
            LocalDate da = a.getOpportunity().getDeadline();
            LocalDate db = b.getOpportunity().getDeadline();
            if (da == null && db == null) return 0;
            if (da == null) return 1;
            if (db == null) return -1;
            return da.compareTo(db);
        });

        return results;
    }

    private RecommendationResultDto evaluateSingleOpportunity(Opportunity opp, RecommendationRequestDto profile) {
        boolean eligible = true;
        int score = 0;
        List<String> matchReasons = new ArrayList<>();
        List<String> mismatchReasons = new ArrayList<>();
        List<String> matchedSkills = new ArrayList<>();

        String rawCategory = profile.getReservationCategory() != null ? profile.getReservationCategory().trim() : "General";
        String normCategory = rawCategory.toUpperCase();
        boolean isPwd = normCategory.contains("PWD") || normCategory.contains("PWBD");
        boolean isReservedCaste = normCategory.contains("SC") || normCategory.contains("ST") || normCategory.contains("OBC");
        String eligCatsStr = opp.getEligibleCategories() != null ? opp.getEligibleCategories() : "";
        String eligCatsUpper = eligCatsStr.toUpperCase();

        // 0. Category Suitability & Reserved Vacancy Check
        if (isPwd && Boolean.FALSE.equals(opp.getPwbdSuitable())) {
            eligible = false;
            mismatchReasons.add("Category / Suitability Mismatch: Official notification explicitly marks this post not suitable / not eligible for PwBD candidates.");
        }

        boolean categoryHasReservation = isCategoryReservedInOpportunity(normCategory, opp, eligCatsUpper);
        boolean isDeputation = opp.getTitle() != null && opp.getTitle().toLowerCase().contains("deputation")
                || (opp.getDescription() != null && opp.getDescription().toLowerCase().contains("deputation basis"));

        // 1. Category-Aware Age & Statutory Relaxation Evaluation
        int ageRelaxation = computeAdmissibleAgeRelaxation(normCategory, categoryHasReservation, isDeputation, opp);
        Integer effectiveMaxAge = opp.getMaxAge() != null ? opp.getMaxAge() + ageRelaxation : null;

        if (profile.getAge() != null) {
            if (profile.getAge() < 16 || profile.getAge() > 62) {
                eligible = false;
                mismatchReasons.add("Age out of statutory bounds: Candidate age (" + profile.getAge() + " yrs) must be between 16 and 62 years.");
            } else if (opp.getMinAge() != null && profile.getAge() < opp.getMinAge()) {
                eligible = false;
                mismatchReasons.add("Age criteria failed: Candidate age (" + profile.getAge() + " yrs) is less than required minimum " + opp.getMinAge() + " yrs.");
            } else if (effectiveMaxAge != null && profile.getAge() > effectiveMaxAge) {
                eligible = false;
                String note;
                if (ageRelaxation > 0) {
                    note = " (including +" + ageRelaxation + " yrs " + rawCategory + " relaxation)";
                } else if (isReservedCaste && !categoryHasReservation) {
                    note = " (" + rawCategory + " age relaxation is not admissible — post has Unreserved / other category vacancies only)";
                } else if (isDeputation) {
                    note = " (Deputation post — upper age limit strictly applies)";
                } else {
                    note = "";
                }
                mismatchReasons.add("Age exceeds upper limit: Candidate (" + profile.getAge() + " yrs) > max " + effectiveMaxAge + " yrs" + note + ".");
            } else if (opp.getMinAge() != null || effectiveMaxAge != null) {
                score += 20;
                String relaxNote = ageRelaxation > 0
                        ? " with +" + ageRelaxation + " yrs " + rawCategory + " relaxation"
                        : ((isReservedCaste && !categoryHasReservation)
                                ? " evaluated under UR standard (no " + rawCategory + " relaxation on UR vacancy)"
                                : "");
                matchReasons.add("Age criteria met (" + (opp.getMinAge() != null ? opp.getMinAge() : 18)
                        + "–" + (effectiveMaxAge != null ? effectiveMaxAge : "Any") + " yrs" + relaxNote + ").");
            } else {
                score += 12;
                matchReasons.add("Age limit varies by scheme/tenure — verify exact cutoff in Official Notification PDF.");
            }
        }

        if (!eligCatsStr.isEmpty()) {
            score += 5;
            if (categoryHasReservation || normCategory.contains("GEN") || normCategory.contains("UR") || normCategory.contains("EWS")) {
                matchReasons.add("Category accepted: " + eligCatsStr + ".");
            } else if (eligible) {
                matchReasons.add("Category note: Competing against Unreserved (UR) merit (" + eligCatsStr + ").");
            }
        }

        // 2. Academic Aggregate Percentage Evaluation (with Category Relaxation)
        if (profile.getPercentage() != null) {
            if (profile.getPercentage() < 0 || profile.getPercentage() > 100) {
                eligible = false;
                mismatchReasons.add("Invalid aggregate percentage (" + profile.getPercentage() + "%): must be between 0% and 100%.");
            } else {
                boolean qualifiesForRelaxedPct = (normCategory.contains("SC") || normCategory.contains("ST") || isPwd)
                        && categoryHasReservation && opp.getRelaxedMinPercentage() != null;
                Double effectiveMinPct = qualifiesForRelaxedPct ? opp.getRelaxedMinPercentage() : opp.getMinPercentage();

                if (effectiveMinPct != null && profile.getPercentage() < effectiveMinPct) {
                    eligible = false;
                    mismatchReasons.add("Academic score (" + profile.getPercentage() + "%) is below required threshold (" + effectiveMinPct + "% for " + rawCategory + ").");
                } else if (effectiveMinPct != null) {
                    score += 15;
                    String pctNote = qualifiesForRelaxedPct
                            ? " (relaxed " + rawCategory + " threshold vs " + opp.getMinPercentage() + "% UR)"
                            : "";
                    matchReasons.add("Aggregate percentage (" + profile.getPercentage() + "%) meets >= " + effectiveMinPct + "% cutoff" + pctNote + ".");
                } else {
                    score += 12;
                    matchReasons.add("Pass class / no rigid % cutoff specified in summary (verify exact conversion norms in PDF).");
                }
            }
        }

        // 3. Qualification & Stream Compatibility Evaluation
        String candQualRaw = profile.getQualification() != null ? profile.getQualification().trim() : "";
        String oppQualRaw = (opp.getQualification() != null ? opp.getQualification() : "") + " " + (opp.getTitle() != null ? opp.getTitle() : "");
        String qualMismatchDetail = checkQualificationCompatibility(candQualRaw, oppQualRaw, opp);

        if (candQualRaw.isBlank()) {
            score += 20;
        } else if (qualMismatchDetail == null) {
            score += 40;
            matchReasons.add("Qualification compatible with criteria: " + opp.getQualification());
        } else {
            eligible = false;
            mismatchReasons.add(qualMismatchDetail);
        }

        // 4. Skills / Interest Domain Overlap (up to 15 pts)
        String haystack = (opp.getTitle() + " " + opp.getField() + " " + opp.getQualification() + " " + opp.getDescription() + " " + opp.getOrganization()).toLowerCase();
        if (profile.getSkills() != null && !profile.getSkills().isBlank()) {
            String[] tokens = profile.getSkills().toLowerCase().split("[,;/]+");
            int hits = 0;
            for (String rawTok : tokens) {
                String tok = rawTok.trim();
                if (tok.length() >= 2 && haystack.contains(tok)) {
                    hits++;
                    matchedSkills.add(rawTok.trim());
                }
            }
            if (hits > 0) {
                score += Math.min(15, hits * 5);
                matchReasons.add("Skill / domain match: " + String.join(", ", matchedSkills));
            }
        } else {
            score += 8;
        }

        // 5. Preferred Category & Location Affinity (up to 10 pts)
        if (profile.getPreferredCategory() == null || "ALL".equalsIgnoreCase(profile.getPreferredCategory())
                || opp.getCategory().name().equalsIgnoreCase(profile.getPreferredCategory())) {
            score += 5;
        }
        String prefLoc = profile.getPreferredLocation() != null ? profile.getPreferredLocation().toLowerCase().trim() : "";
        String oppLoc = opp.getLocation() != null ? opp.getLocation().toLowerCase() : "";
        if (prefLoc.isEmpty() || "all".equals(prefLoc) || "all india".equals(prefLoc)
                || oppLoc.contains(prefLoc) || oppLoc.contains("all india") || oppLoc.contains("pan india")) {
            score += 5;
            if (!prefLoc.isEmpty() && !"all".equals(prefLoc) && !"all india".equals(prefLoc)) {
                matchReasons.add("Location compatibility: " + opp.getLocation());
            }
        }

        score = Math.max(0, Math.min(100, score));
        String tier;
        if (!eligible) {
            tier = "NOT_ELIGIBLE";
            score = Math.min(score, 45);
        } else if (score >= 80) {
            tier = "HIGHLY_RECOMMENDED";
        } else if (score >= 60) {
            tier = "ELIGIBLE_MATCH";
        } else {
            tier = "PARTIAL_MATCH";
        }

        RecommendationResultDto dto = new RecommendationResultDto();
        dto.setOpportunity(opp);
        dto.setEligible(eligible);
        dto.setMatchScore(score);
        dto.setMatchTier(tier);
        dto.setEffectiveMaxAge(effectiveMaxAge);
        dto.setAgeRelaxationApplied(ageRelaxation);
        dto.setMatchedSkills(matchedSkills);
        dto.setMatchReasons(matchReasons);
        dto.setMismatchReasons(mismatchReasons);
        return dto;
    }

    private boolean isCategoryReservedInOpportunity(String normCategory, Opportunity opp, String eligCatsUpper) {
        if (Boolean.FALSE.equals(opp.getPwbdSuitable()) && (normCategory.contains("PWD") || normCategory.contains("PWBD"))) {
            return false;
        }
        if (Boolean.TRUE.equals(opp.getUrOnlyPost())) {
            return (normCategory.contains("PWD") || normCategory.contains("PWBD")) && Boolean.TRUE.equals(opp.getPwbdSuitable())
                    && eligCatsUpper.contains("PWBD +10");
        }
        if (eligCatsUpper.isBlank() || eligCatsUpper.contains("ALL CATEGORIES")) {
            return true;
        }
        if (normCategory.contains("PWD") || normCategory.contains("PWBD")) {
            return Boolean.TRUE.equals(opp.getPwbdSuitable()) && (eligCatsUpper.contains("PWBD") || eligCatsUpper.contains("PWD"));
        }
        if (normCategory.contains("SC")) return eligCatsUpper.matches(".*\\bSC\\b.*") && !eligCatsUpper.contains("NO SC");
        if (normCategory.contains("ST")) return eligCatsUpper.matches(".*\\bST\\b.*") && !eligCatsUpper.contains("NO ST");
        if (normCategory.contains("OBC")) return eligCatsUpper.contains("OBC") && !eligCatsUpper.contains("NO OBC");
        if (normCategory.contains("EWS")) return eligCatsUpper.contains("EWS");
        return true;
    }

    private int computeAdmissibleAgeRelaxation(String normCategory, boolean categoryHasReservation,
                                               boolean isDeputation, Opportunity opp) {
        if (isDeputation) return 0;
        if (normCategory.contains("PWD") || normCategory.contains("PWBD")) {
            return (Boolean.TRUE.equals(opp.getPwbdSuitable()) && categoryHasReservation) ? 10 : 0;
        }
        if (!categoryHasReservation) return 0;
        if (normCategory.contains("SC") || normCategory.contains("ST")) return 5;
        if (normCategory.contains("OBC")) return 3;
        return 0;
    }

    private String normalizeQualToken(String raw) {
        if (raw == null) return "";
        return " " + raw.toLowerCase()
                .replaceAll("b\\.\\s*tech", " btech ")
                .replaceAll("m\\.\\s*tech", " mtech ")
                .replaceAll("b\\.\\s*sc", " bsc ")
                .replaceAll("m\\.\\s*sc", " msc ")
                .replaceAll("b\\.\\s*com", " bcom ")
                .replaceAll("m\\.\\s*com", " mcom ")
                .replaceAll("b\\.\\s*a\\b", " ba ")
                .replaceAll("m\\.\\s*a\\b", " ma ")
                .replaceAll("b\\.\\s*e\\b", " be ")
                .replaceAll("m\\.\\s*e\\b", " me ")
                .replaceAll("ph\\.\\s*d", " phd ")
                .replaceAll("[^a-z0-9+\\s]", " ")
                .replaceAll("\\s+", " ")
                .trim() + " ";
    }

    /**
     * Returns null if compatible, or an explanatory mismatch message if incompatible.
     */
    private String checkQualificationCompatibility(String candQualRaw, String oppTextRaw, Opportunity opp) {
        if (candQualRaw == null || candQualRaw.isBlank()) return null;

        String cand = normalizeQualToken(candQualRaw);
        String oppTxt = normalizeQualToken(oppTextRaw);

        boolean candPhd = cand.contains(" phd ") || cand.contains(" doctorate ");
        boolean candMedical = cand.contains(" mbbs ") || cand.contains(" md ") || cand.contains(" medical ") || cand.contains(" dnb ")
                || cand.contains(" doctor of medicine ") || cand.contains(" diplomate national board ");
        boolean candPsych = cand.contains(" psychology ") || cand.contains(" counselling ") || cand.contains(" counseling ");
        boolean candFinance = cand.contains(" ca ") || cand.contains(" cma ") || cand.contains(" icwa ") || cand.contains(" chartered ") || cand.contains(" mcom ") || cand.contains(" bcom ") || cand.contains(" finance ") || cand.contains(" sas ");
        boolean candMca = cand.contains(" mca ");
        boolean candMsc = cand.contains(" msc ");
        boolean candPg = candPhd || candMca || candMsc || cand.contains(" mtech ") || cand.contains(" me ") || cand.contains(" mba ") || cand.contains(" ma ") || cand.contains(" post graduate ") || cand.contains(" postgraduate ") || cand.contains(" master ");
        boolean candEng = cand.contains(" btech ") || cand.contains(" be ") || cand.contains(" engineering ") || cand.contains(" mtech ") || cand.contains(" me ");
        boolean candGrad = candPg || candEng || candMedical || candFinance
                || cand.contains(" bsc ") || cand.contains(" bca ") || cand.contains(" bba ") || cand.contains(" bms ") || cand.contains(" ba ")
                || cand.contains(" graduate ") || cand.contains(" bachelor ") || cand.contains(" degree ");
        boolean candDiploma = cand.contains(" diploma ") || cand.contains(" polytechnic ");
        boolean candIti = cand.contains(" iti ") || cand.contains(" ncvt ") || cand.contains(" scvt ");
        boolean cand12 = candGrad || candDiploma || cand.contains(" 12th ") || cand.contains(" 10+2 ") || cand.contains(" hsc ") || cand.contains(" intermediate ") || cand.contains(" higher secondary ");
        boolean cand10 = cand12 || candIti || cand.contains(" 10th ") || cand.contains(" matric ") || cand.contains(" sslc ");

        // 1. Multi-post advertisements: eligible if candidate satisfies ANY post stream in the notice
        if (oppTxt.contains(" multi post ") || (oppTxt.contains(" security officer ") && oppTxt.contains(" mts "))) {
            // CSIR Combined Advt: MTS/Driver (10th), JHT (Master's + Translation), Security Officer/SA (Ex-Servicemen)
            return cand10 ? null : mismatchMsg(opp, candQualRaw);
        }

        // 2. Specialized Ex-Servicemen Security post (CSIR-CMERI Security Assistant)
        if ((oppTxt.contains(" ex servicem") || oppTxt.contains(" ex-servicem")) && oppTxt.contains(" jco ") && !oppTxt.contains(" mts ")) {
            boolean matchesEsm = cand.contains(" ex servicem") || cand.contains(" servicemen ") || cand.contains(" jco ") || cand.contains(" army ") || cand.contains(" defence ") || cand.contains(" paramilitary ");
            return matchesEsm ? null : "Qualification mismatch: Requires Ex-Servicemen JCO (Army/Paramilitary with 5 yrs security experience); entered '" + candQualRaw + "'.";
        }

        // 3. Medical Specialist / Medical Officer posts (BEL MO, UPSC Advt 14/2026)
        if (oppTxt.contains(" mbbs ") || oppTxt.contains(" medical officer ") || oppTxt.contains(" bacteriology ") || oppTxt.contains(" microbiology ") || oppTxt.contains(" doctor of medicine ")) {
            if (!candMedical) {
                return mismatchMsg(opp, candQualRaw);
            }
            if ((oppTxt.contains(" doctor of medicine ") || oppTxt.contains(" dnb ")) && !(cand.contains(" md ") || cand.contains(" dnb ") || cand.contains(" doctor of medicine ") || cand.contains(" diplomate national board ") || candPhd || candMsc)) {
                return "Qualification mismatch: Requires PG Medical / MD / DNB / M.Sc+Ph.D specialist degree (Entered '" + candQualRaw + "').";
            }
            return null;
        }

        // 4. Clinical Psychology Counsellor (SEBI)
        if (oppTxt.contains(" psychology ") || oppTxt.contains(" counsellor ")) {
            boolean ok = candPsych || (candPg && (cand.contains(" ma ") || cand.contains(" msc ") || cand.contains(" post graduate ") || cand.contains(" mba ")));
            return ok ? null : mismatchMsg(opp, candQualRaw);
        }

        // 5. CA / CMA Intermediate (BEL MIT)
        if (oppTxt.contains(" cma ") || oppTxt.contains(" chartered accountant ") || oppTxt.contains(" icwa ")) {
            return (candFinance || cand.contains(" mcom ")) ? null : mismatchMsg(opp, candQualRaw);
        }

        // 6. ISRO Deputation / Any Graduate in any discipline
        if (oppTxt.contains(" graduate in any discipline ") || (oppTxt.contains(" accounts officer ") && oppTxt.contains(" graduate "))) {
            return candGrad ? null : mismatchMsg(opp, candQualRaw);
        }

        // 7. Apprentice (BEL Walk-In Apprentice / NATS 2.0)
        if (oppTxt.contains(" apprentice ")) {
            boolean allowsGeneralGrad = oppTxt.contains(" bsc ") || oppTxt.contains(" general stream ");
            boolean allowsDiploma = oppTxt.contains(" diploma ");
            boolean allowsIti = oppTxt.contains(" iti ") || oppTxt.contains(" ncvt ");
            boolean ok = candEng || (allowsGeneralGrad && candGrad) || (allowsDiploma && candDiploma) || (allowsIti && candIti);
            if (!ok) return mismatchMsg(opp, candQualRaw);
            if (candEng && !allowsGeneralGrad) {
                // Only Graduate Engineering -> check branch
                return checkEngineeringBranchCompatibility(cand, oppTxt, opp, candQualRaw);
            }
            if (candEng) {
                return checkEngineeringBranchCompatibility(cand, oppTxt, opp, candQualRaw);
            }
            return null;
        }

        // 8. Doctoral Fellowship (PMRF)
        if (oppTxt.contains(" phd ") || oppTxt.contains(" pmrf ")) {
            boolean ok = candPhd || (candEng && oppTxt.contains(" btech ")) || (candMsc && oppTxt.contains(" msc ")) || (cand.contains(" mtech ") && oppTxt.contains(" mtech "));
            return ok ? null : mismatchMsg(opp, candQualRaw);
        }

        // 9. DST INSPIRE (10+2 Top 1% Science OR PG Science/Engg)
        if (oppTxt.contains(" inspire ")) {
            boolean ok = candGrad || cand12;
            return ok ? null : mismatchMsg(opp, candQualRaw);
        }

        // 10. Engineering + Optional MCA/M.Sc/Diploma posts (BEL, POWERGRID, HAL, NIC, DRDO, ISRO)
        if (oppTxt.contains(" btech ") || oppTxt.contains(" be ") || oppTxt.contains(" engineering ") || oppTxt.contains(" engg ")) {
            if (candMca && oppTxt.contains(" mca ")) return null;
            if (candMsc && oppTxt.contains(" msc ")) return null;
            if (candDiploma && oppTxt.contains(" diploma ")) return null;
            if (candEng) {
                return checkEngineeringBranchCompatibility(cand, oppTxt, opp, candQualRaw);
            }
            if ((oppTxt.contains(" any discipline ") || oppTxt.contains(" any degree ")) && candGrad) return null;
            return mismatchMsg(opp, candQualRaw);
        }

        // 11. Pure Master's / PG
        if (oppTxt.contains(" master ") || oppTxt.contains(" mtech ") || oppTxt.contains(" msc ")) {
            return candPg ? null : mismatchMsg(opp, candQualRaw);
        }

        // 12. Pure Diploma
        if (oppTxt.contains(" diploma ")) {
            return (candDiploma || candEng) ? null : mismatchMsg(opp, candQualRaw);
        }

        // 13. 10+2 / Higher Secondary (e.g. NSP Schemes)
        if (oppTxt.contains(" 10+2 ") || oppTxt.contains(" 12th ") || oppTxt.contains(" higher secondary ")) {
            return cand12 ? null : mismatchMsg(opp, candQualRaw);
        }

        // 14. 10th / Matriculation
        if (oppTxt.contains(" 10th ") || oppTxt.contains(" matric ") || oppTxt.contains(" sslc ")) {
            return cand10 ? null : mismatchMsg(opp, candQualRaw);
        }

        // 15. General Bachelor's Degree / Graduate
        if (oppTxt.contains(" degree ") || oppTxt.contains(" graduate ") || oppTxt.contains(" bachelor ")) {
            return candGrad ? null : mismatchMsg(opp, candQualRaw);
        }

        // 16. Fallback when notification genuinely defers qualification to external PDF ("as prescribed")
        if (oppTxt.contains(" prescribed in ") || oppTxt.contains(" as per respective ")) {
            return candGrad ? null : mismatchMsg(opp, candQualRaw);
        }
        return candGrad ? null : mismatchMsg(opp, candQualRaw);
    }

    private String checkEngineeringBranchCompatibility(String cand, String oppTxt, Opportunity opp, String candQualRaw) {
        boolean candCs = cand.contains(" computer ") || cand.contains(" cse ") || cand.contains(" cs ") || cand.contains(" information technology ") || cand.contains(" it ") || cand.contains(" software ");
        boolean candEc = cand.contains(" electronics ") || cand.contains(" ece ") || cand.contains(" telecommunication ") || cand.contains(" telecom ");
        boolean candEe = cand.contains(" electrical ") && !candEc;
        boolean candMech = cand.contains(" mechanical ") || cand.contains(" mech ");
        boolean candCivil = cand.contains(" civil ");

        // If candidate did NOT specify an engineering branch (just "B.Tech / B.E"), allow match
        if (!candCs && !candEc && !candEe && !candMech && !candCivil) {
            return null;
        }

        boolean oppNamesBranches = oppTxt.contains(" computer ") || oppTxt.contains(" electronics ") || oppTxt.contains(" electrical ") || oppTxt.contains(" mechanical ") || oppTxt.contains(" civil ");
        if (!oppNamesBranches) return null;

        boolean oppCs = oppTxt.contains(" computer ") || oppTxt.contains(" information technology ");
        boolean oppEc = oppTxt.contains(" electronics ") || oppTxt.contains(" telecommunication ") || oppTxt.contains(" ece ");
        boolean oppEe = oppTxt.contains(" electrical ");
        boolean oppMech = oppTxt.contains(" mechanical ") || oppTxt.contains(" mech ");
        boolean oppCivil = oppTxt.contains(" civil ");

        if ((candCs && oppCs) || (candEc && oppEc) || (candEe && oppEe) || (candMech && oppMech) || (candCivil && oppCivil)) {
            return null;
        }
        return "Discipline / Branch Mismatch: Notification specifies restricted disciplines (" + opp.getQualification() + "), which does not include '" + candQualRaw + "'.";
    }

    private String mismatchMsg(Opportunity opp, String candQualRaw) {
        return "Qualification mismatch: Requires '" + opp.getQualification() + "' (Candidate profile: '" + candQualRaw + "').";
    }
}
