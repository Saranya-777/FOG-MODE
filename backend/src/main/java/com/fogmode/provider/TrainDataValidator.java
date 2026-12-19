package com.fogmode.provider;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Validates train numbers, stations, timestamps, and data freshness.
 */
public final class TrainDataValidator {

    // Indian Railways trains use 5 digits (e.g. 12301). Allow 3-8 alphanumeric codes for demo/international compatibility.
    private static final Pattern TRAIN_NUMBER_PATTERN = Pattern.compile("^[A-Za-z0-9]{4,8}$");
    private static final Pattern INVALID_TRAIN_ONLY_ZERO = Pattern.compile("^0+$");

    private final int staleThresholdMinutes;

    public TrainDataValidator(int staleThresholdMinutes) {
        this.staleThresholdMinutes = Math.max(1, staleThresholdMinutes);
    }

    public boolean isValidTrainNumber(String trainNumber) {
        if (trainNumber == null || trainNumber.isBlank()) return false;
        String trimmed = trainNumber.trim();
        if (!TRAIN_NUMBER_PATTERN.matcher(trimmed).matches()) return false;
        if (INVALID_TRAIN_ONLY_ZERO.matcher(trimmed).matches()) return false;
        return true;
    }

    public boolean isValidStation(String station) {
        if (station == null || station.isBlank()) return false;
        String trimmed = station.trim();
        return trimmed.length() >= 2 && trimmed.length() <= 80;
    }

    public List<String> validateJourneyInput(
        String firstTrainNumber,
        String connectingTrainNumber,
        String connectingStation,
        String scheduledArrival,
        String estimatedArrival,
        String connectingDeparture,
        Integer transferTimeMinutes
    ) {
        List<String> errors = new ArrayList<>();
        if (!isValidTrainNumber(firstTrainNumber)) {
            errors.add("Invalid first train number '" + safe(firstTrainNumber) + "'. Use 4–8 alphanumeric characters (e.g., 12301).");
        }
        if (!isValidTrainNumber(connectingTrainNumber)) {
            errors.add("Invalid connecting train number '" + safe(connectingTrainNumber) + "'. Use 4–8 alphanumeric characters (e.g., 12952).");
        }
        if (!isBlank(firstTrainNumber) && !isBlank(connectingTrainNumber)
            && firstTrainNumber.trim().equalsIgnoreCase(connectingTrainNumber.trim())) {
            errors.add("First train and connecting train cannot be the same train number.");
        }
        if (!isValidStation(connectingStation)) {
            errors.add("Connecting station must be between 2 and 80 characters.");
        }
        if (transferTimeMinutes == null || transferTimeMinutes < 0 || transferTimeMinutes > 360) {
            errors.add("Required transfer time must be between 0 and 360 minutes.");
        }
        if (!isBlank(scheduledArrival) && !isSupportedTimeFormat(scheduledArrival)) {
            errors.add("First train scheduled arrival must be in HH:mm or ISO-8601 format.");
        }
        if (!isBlank(estimatedArrival) && !isSupportedTimeFormat(estimatedArrival)) {
            errors.add("First train estimated arrival must be in HH:mm or ISO-8601 format.");
        }
        if (!isBlank(connectingDeparture) && !isSupportedTimeFormat(connectingDeparture)) {
            errors.add("Connecting train departure must be in HH:mm or ISO-8601 format.");
        }
        return errors;
    }

    public static boolean isSupportedTimeFormat(String value) {
        if (value == null || value.isBlank()) return false;
        String t = value.trim();
        if (t.matches("^([01]?\\d|2[0-3]):[0-5]\\d(:[0-5]\\d)?$")) return true;
        try {
            Instant.parse(t);
            return true;
        } catch (DateTimeParseException ignored) {}
        try {
            java.time.OffsetDateTime.parse(t);
            return true;
        } catch (DateTimeParseException ignored) {}
        try {
            java.time.LocalDateTime.parse(t);
            return true;
        } catch (DateTimeParseException ignored) {}
        return false;
    }

    public FreshnessCheck checkFreshness(String lastUpdatedIso, Instant now) {
        if (isBlank(lastUpdatedIso)) {
            return new FreshnessCheck(null, false, "UNKNOWN", "Last-updated timestamp is missing.");
        }
        try {
            Instant updated = Instant.parse(lastUpdatedIso.trim());
            long age = Math.max(0L, Duration.between(updated, now).toMinutes());
            boolean stale = age > staleThresholdMinutes;
            return new FreshnessCheck(
                age,
                stale,
                stale ? "STALE" : "FRESH",
                stale ? "Data is " + age + " minutes old (exceeds " + staleThresholdMinutes + "m threshold)." : "Data updated " + age + " minutes ago."
            );
        } catch (DateTimeParseException e) {
            return new FreshnessCheck(null, true, "INVALID_TIMESTAMP", "Last-updated timestamp could not be parsed.");
        }
    }

    public int getStaleThresholdMinutes() {
        return staleThresholdMinutes;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static String safe(String s) {
        return s == null ? "(empty)" : s.trim();
    }

    public record FreshnessCheck(Long ageMinutes, boolean stale, String status, String message) {}
}
