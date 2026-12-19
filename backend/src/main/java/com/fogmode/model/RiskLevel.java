package com.fogmode.model;

/**
 * Project-defined demo risk tiers for FOG MODE.
 * These thresholds are NOT official railway standards.
 */
public enum RiskLevel {
    LOW("Low Risk", "30 minutes or more of remaining buffer (project-defined demo threshold)."),
    MODERATE("Moderate Risk", "10–29 minutes of remaining buffer (project-defined demo threshold)."),
    HIGH("High Risk", "Below 10 minutes remaining or negative buffer (project-defined demo threshold)."),
    INDETERMINATE("Indeterminate", "Insufficient or invalid train timing data to calculate buffer.");

    private final String label;
    private final String description;

    RiskLevel(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }
}
