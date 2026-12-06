package com.sit.govopp.dto;

public class RecommendationRequestDto {
    private String qualification;         // e.g. "B.Tech / B.E", "M.Tech", "Diploma", "Graduate", "12th", "10th", "Ph.D"
    private String skills;                // e.g. "Computer Science, Electronics, AI, Radar, Cybersecurity"
    private Integer age;
    private Double percentage;
    private String reservationCategory;   // General, EWS, OBC, SC, ST, PwD
    private String preferredLocation;     // e.g. "Bengaluru", "All India", "Karnataka"
    private String preferredCategory;     // ALL, RECRUITMENT, SCHOLARSHIP, FELLOWSHIP, INTERNSHIP, COMPETITIVE_EXAM
    private Boolean includeExpired = false;

    public RecommendationRequestDto() {}

    public String getQualification() { return qualification; }
    public void setQualification(String qualification) { this.qualification = qualification; }

    public String getSkills() { return skills; }
    public void setSkills(String skills) { this.skills = skills; }

    public Integer getAge() { return age; }
    public void setAge(Integer age) { this.age = age; }

    public Double getPercentage() { return percentage; }
    public void setPercentage(Double percentage) { this.percentage = percentage; }

    public String getReservationCategory() { return reservationCategory; }
    public void setReservationCategory(String reservationCategory) { this.reservationCategory = reservationCategory; }

    public String getPreferredLocation() { return preferredLocation; }
    public void setPreferredLocation(String preferredLocation) { this.preferredLocation = preferredLocation; }

    public String getPreferredCategory() { return preferredCategory; }
    public void setPreferredCategory(String preferredCategory) { this.preferredCategory = preferredCategory; }

    public Boolean getIncludeExpired() { return Boolean.TRUE.equals(includeExpired); }
    public void setIncludeExpired(Boolean includeExpired) { this.includeExpired = includeExpired; }
}
