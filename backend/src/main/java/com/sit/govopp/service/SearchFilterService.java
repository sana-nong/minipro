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

        // Dynamically compute days remaining and status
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
                predicates.add(cb.like(cb.lower(root.get("qualification")), "%" + filter.getQualification().trim().toLowerCase() + "%"));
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
     * Objective 3 Full Profile Recommendation Engine:
     * Scores and ranks opportunities by qualification compatibility, reservation age relaxations,
     * academic percentage, domain/skill overlap, category preference, and location.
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

        // 1. Reservation Category Age Relaxation (Central Government Statutory Norms)
        int ageRelaxation = computeAgeRelaxation(profile.getReservationCategory());
        Integer effectiveMaxAge = opp.getMaxAge() != null ? opp.getMaxAge() + ageRelaxation : null;

        if (profile.getAge() != null) {
            if (profile.getAge() < 16 || profile.getAge() > 62) {
                eligible = false;
                mismatchReasons.add("Age out of statutory bounds: Candidate age (" + profile.getAge() + " yrs) must be between 16 and 62 years for public sector/academic notices.");
            } else if (opp.getMinAge() != null && profile.getAge() < opp.getMinAge()) {
                eligible = false;
                mismatchReasons.add("Age criteria failed: Candidate age (" + profile.getAge() + " yrs) is less than required minimum " + opp.getMinAge() + " yrs.");
            } else if (effectiveMaxAge != null && profile.getAge() > effectiveMaxAge) {
                eligible = false;
                String relaxNote = ageRelaxation > 0 ? " (including +" + ageRelaxation + " yrs " + profile.getReservationCategory() + " relaxation)" : "";
                mismatchReasons.add("Age exceeds upper limit: Candidate (" + profile.getAge() + " yrs) > max " + effectiveMaxAge + " yrs" + relaxNote + ".");
            } else if (opp.getMinAge() != null || effectiveMaxAge != null) {
                score += 20;
                String relaxNote = ageRelaxation > 0 ? " with +" + ageRelaxation + " yrs " + profile.getReservationCategory() + " relaxation" : "";
                matchReasons.add("Age criteria met (" + (opp.getMinAge() != null ? opp.getMinAge() : 18)
                        + "–" + (effectiveMaxAge != null ? effectiveMaxAge : "Any") + " yrs" + relaxNote + ").");
            } else {
                score += 12;
                matchReasons.add("Age limit varies by post/scheme — verify exact age cutoff in Official Notification PDF.");
            }
        }

        // 2. Academic Percentage Evaluation
        if (profile.getPercentage() != null) {
            if (opp.getMinPercentage() != null && profile.getPercentage() < opp.getMinPercentage()) {
                eligible = false;
                mismatchReasons.add("Academic score (" + profile.getPercentage() + "%) is below threshold (" + opp.getMinPercentage() + "%).");
            } else if (opp.getMinPercentage() != null) {
                score += 15;
                matchReasons.add("Academic percentage (" + profile.getPercentage() + "%) satisfies >= " + opp.getMinPercentage() + "% requirement.");
            } else {
                score += 12;
                matchReasons.add("No fixed minimum percentage cutoff extracted (verify relaxation/pass criteria in PDF).");
            }
        }

        // 3. Qualification & Stream Compatibility
        String candQualRaw = profile.getQualification() != null ? profile.getQualification().toLowerCase() : "";
        String oppQualRaw = (opp.getQualification() + " " + opp.getTitle()).toLowerCase();

        boolean qualMatch = evaluateQualificationMatch(candQualRaw, oppQualRaw);
        if (candQualRaw.isBlank()) {
            score += 20;
        } else if (qualMatch) {
            score += 40;
            matchReasons.add("Qualification matches official criteria: " + opp.getQualification());
        } else {
            eligible = false;
            mismatchReasons.add("Qualification mismatch: Requires '" + opp.getQualification() + "' (Candidate profile: '" + profile.getQualification() + "').");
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

    private int computeAgeRelaxation(String category) {
        if (category == null) return 0;
        String c = category.trim().toUpperCase();
        if (c.contains("PWD")) return 10;
        if (c.contains("SC") || c.contains("ST")) return 5;
        if (c.contains("OBC")) return 3;
        return 0;
    }

    private boolean evaluateQualificationMatch(String candQual, String oppText) {
        if (candQual.isBlank() || oppText.contains("prescribed in") || oppText.contains("refer official")
                || oppText.contains("as per")) {
            return true;
        }
        boolean candPhd = candQual.contains("ph.d") || candQual.contains("phd") || candQual.contains("doctorate");
        boolean candPg = candPhd || candQual.contains("m.tech") || candQual.contains("m.e") || candQual.contains("m.sc")
                || candQual.contains("mca") || candQual.contains("mba") || candQual.contains("post graduate");
        boolean candEng = candQual.contains("b.tech") || candQual.contains("b.e") || candQual.contains("engineering") || candQual.contains("m.tech");
        boolean candGrad = candPg || candEng || candQual.contains("b.sc") || candQual.contains("b.com") || candQual.contains("b.a")
                || candQual.contains("bca") || candQual.contains("graduate") || candQual.contains("bachelor") || candQual.contains("degree");
        boolean candDiploma = candQual.contains("diploma") || candQual.contains("iti");
        boolean cand12 = candGrad || candDiploma || candQual.contains("12th") || candQual.contains("10+2") || candQual.contains("hsc");
        boolean cand10 = true; // Any candidate entering 10th or higher has completed 10th

        // Specialized medical / chartered accountancy checks
        if (oppText.contains("mbbs") || oppText.contains("medical officer")) {
            return candQual.contains("mbbs") || candQual.contains("md") || candQual.contains("medical");
        }
        if (oppText.contains("chartered accountant") || oppText.contains("icwa") || oppText.contains("cma")) {
            return candQual.contains("ca") || candQual.contains("cma") || candQual.contains("icwa") || candQual.contains("m.com") || candQual.contains("finance");
        }
        if (oppText.contains("ph.d") || oppText.contains("phd")) {
            return candPhd || oppText.contains("b.tech") && candEng || oppText.contains("m.tech") && candPg;
        }
        if ((oppText.contains("m.tech") || oppText.contains("m.sc") || oppText.contains("master"))
                && !oppText.contains("b.tech") && !oppText.contains("b.e") && !oppText.contains("bachelor") && !oppText.contains("degree")) {
            return candPg;
        }
        if (oppText.contains("b.e") || oppText.contains("b.tech") || oppText.contains("engineering")) {
            if (oppText.contains("diploma") && candDiploma) return true;
            if (oppText.contains("mca") && candQual.contains("mca")) return true;
            if (oppText.contains("m.sc") && candQual.contains("m.sc")) return true;
            return candEng || (oppText.contains("any") && candGrad);
        }
        if (oppText.contains("diploma")) {
            return candDiploma || candEng;
        }
        if (oppText.contains("10+2") || oppText.contains("12th") || oppText.contains("higher secondary")) {
            return cand12;
        }
        if (oppText.contains("10th") || oppText.contains("matric") || oppText.contains("sslc") || oppText.contains("mts")) {
            return cand10;
        }
        if (oppText.contains("degree") || oppText.contains("graduate") || oppText.contains("bachelor")) {
            return candGrad;
        }
        return true;
    }
}
