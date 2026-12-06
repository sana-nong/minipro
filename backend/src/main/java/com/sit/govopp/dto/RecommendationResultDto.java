package com.sit.govopp.dto;

import com.sit.govopp.entity.Opportunity;
import java.util.List;

public class RecommendationResultDto {
    private Opportunity opportunity;
    private boolean eligible;
    private int matchScore;
    private String matchTier; // HIGHLY_RECOMMENDED, ELIGIBLE_MATCH, PARTIAL_MATCH, NOT_ELIGIBLE
    private Integer effectiveMaxAge;
    private int ageRelaxationApplied;
    private List<String> matchedSkills;
    private List<String> matchReasons;
    private List<String> mismatchReasons;

    public RecommendationResultDto() {}

    public Opportunity getOpportunity() { return opportunity; }
    public void setOpportunity(Opportunity opportunity) { this.opportunity = opportunity; }

    public boolean isEligible() { return eligible; }
    public void setEligible(boolean eligible) { this.eligible = eligible; }

    public int getMatchScore() { return matchScore; }
    public void setMatchScore(int matchScore) { this.matchScore = matchScore; }

    public String getMatchTier() { return matchTier; }
    public void setMatchTier(String matchTier) { this.matchTier = matchTier; }

    public Integer getEffectiveMaxAge() { return effectiveMaxAge; }
    public void setEffectiveMaxAge(Integer effectiveMaxAge) { this.effectiveMaxAge = effectiveMaxAge; }

    public int getAgeRelaxationApplied() { return ageRelaxationApplied; }
    public void setAgeRelaxationApplied(int ageRelaxationApplied) { this.ageRelaxationApplied = ageRelaxationApplied; }

    public List<String> getMatchedSkills() { return matchedSkills; }
    public void setMatchedSkills(List<String> matchedSkills) { this.matchedSkills = matchedSkills; }

    public List<String> getMatchReasons() { return matchReasons; }
    public void setMatchReasons(List<String> matchReasons) { this.matchReasons = matchReasons; }

    public List<String> getMismatchReasons() { return mismatchReasons; }
    public void setMismatchReasons(List<String> mismatchReasons) { this.mismatchReasons = mismatchReasons; }
}
