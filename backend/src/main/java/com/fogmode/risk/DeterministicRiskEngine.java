package com.fogmode.risk;

import com.fogmode.model.Journey;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.RiskLevel;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;

/**
 * Deterministic Java connection risk calculator for FOG MODE.
 *
 * Formula:
 *   Available Buffer = Connecting Train Departure - (First Train Estimated Arrival + Transfer Time)
 *
 * Project-defined demo thresholds (NOT official railway standards):
 *   - LOW: >= 30 minutes
 *   - MODERATE: 10–29 minutes
 *   - HIGH: < 10 minutes
 *   - Negative buffer: estimated transfer window has been exceeded
 */
public final class DeterministicRiskEngine {

    public static final int LOW_RISK_MIN_BUFFER = 30;
    public static final int MODERATE_RISK_MIN_BUFFER = 10;
    public static final String THRESHOLD_DISCLAIMER =
        "Project-defined demo thresholds (LOW >= 30m, MODERATE 10–29m, HIGH < 10m); not official railway standards.";

    private final int staleThresholdMinutes;

    public DeterministicRiskEngine() {
        this(15);
    }

    public DeterministicRiskEngine(int staleThresholdMinutes) {
        this.staleThresholdMinutes = Math.max(1, staleThresholdMinutes);
    }

    public RiskAssessment assess(Journey journey, Instant now) {
        List<String> uncertaintyFlags = new ArrayList<>();
        String etaStr = journey.getFirstTrainEstimatedArrival();
        String depStr = journey.getConnectingTrainDeparture();
        String schedStr = journey.getFirstTrainScheduledArrival();
        int transferMinutes = journey.getTransferTimeMinutes();

        if (journey.isSimulated()) {
            uncertaintyFlags.add("Simulated demo train data is active; verify official railway timings before travel.");
        }

        // Freshness check
        Long ageMinutes = null;
        boolean stale = false;
        String freshnessStatus = "UNKNOWN";
        if (journey.getLastDataUpdated() != null && !journey.getLastDataUpdated().isBlank()) {
            try {
                Instant updated = Instant.parse(journey.getLastDataUpdated().trim());
                ageMinutes = Math.max(0L, Duration.between(updated, now).toMinutes());
                if (ageMinutes > staleThresholdMinutes) {
                    stale = true;
                    freshnessStatus = "STALE";
                    uncertaintyFlags.add("Train status data is stale (" + ageMinutes + " min old; threshold " + staleThresholdMinutes + " min).");
                } else {
                    freshnessStatus = "FRESH";
                }
            } catch (DateTimeParseException e) {
                freshnessStatus = "UNPARSEABLE_TIMESTAMP";
                uncertaintyFlags.add("Last-updated timestamp could not be parsed.");
            }
        } else {
            uncertaintyFlags.add("Last-updated timestamp is missing; data freshness cannot be confirmed.");
        }

        // Missing or unparseable required timing fields -> INDETERMINATE (never invent values!)
        if (isBlank(etaStr) || isBlank(depStr)) {
            if (isBlank(etaStr)) uncertaintyFlags.add("First train estimated arrival time is missing.");
            if (isBlank(depStr)) uncertaintyFlags.add("Connecting train departure time is missing.");
            return new RiskAssessment(
                journey.getId(),
                RiskLevel.INDETERMINATE,
                null,
                false,
                50,
                calculateDelayMinutes(schedStr, etaStr),
                transferMinutes,
                etaStr,
                depStr,
                "Cannot calculate: missing first-train ETA and/or connecting-train departure.",
                "Required timing data is missing, so connection buffer cannot be computed reliably.",
                uncertaintyFlags,
                THRESHOLD_DISCLAIMER,
                freshnessStatus,
                ageMinutes,
                stale,
                now.toString()
            );
        }

        if (transferMinutes < 0) {
            uncertaintyFlags.add("Transfer time is negative and invalid.");
            return new RiskAssessment(
                journey.getId(),
                RiskLevel.INDETERMINATE,
                null,
                false,
                50,
                calculateDelayMinutes(schedStr, etaStr),
                transferMinutes,
                etaStr,
                depStr,
                "Cannot calculate: negative transfer time is invalid.",
                "Station transfer time must be zero or a positive number of minutes.",
                uncertaintyFlags,
                THRESHOLD_DISCLAIMER,
                freshnessStatus,
                ageMinutes,
                stale,
                now.toString()
            );
        }

        Integer bufferMinutes = computeDifferenceMinutes(etaStr, depStr, uncertaintyFlags);
        if (bufferMinutes == null) {
            uncertaintyFlags.add("One or more time values have an unsupported format (use ISO-8601 or HH:mm).");
            return new RiskAssessment(
                journey.getId(),
                RiskLevel.INDETERMINATE,
                null,
                false,
                50,
                calculateDelayMinutes(schedStr, etaStr),
                transferMinutes,
                etaStr,
                depStr,
                "Cannot calculate: invalid time format.",
                "Unable to parse arrival/departure timestamps.",
                uncertaintyFlags,
                THRESHOLD_DISCLAIMER,
                freshnessStatus,
                ageMinutes,
                stale,
                now.toString()
            );
        }

        int availableBuffer = bufferMinutes - transferMinutes;
        boolean bufferExceeded = availableBuffer < 0;
        Integer delayMinutes = calculateDelayMinutes(schedStr, etaStr);
        if (delayMinutes == null && !isBlank(schedStr)) {
            uncertaintyFlags.add("Could not compute exact delay from scheduled vs estimated arrival.");
        } else if (isBlank(schedStr)) {
            uncertaintyFlags.add("Scheduled arrival time missing; delay relative to schedule could not be calculated.");
        } else if (delayMinutes >= 45) {
            uncertaintyFlags.add("Large ongoing delay (" + delayMinutes + " min) may continue to grow during foggy conditions.");
        }

        RiskLevel riskLevel;
        int riskScore;
        String primaryReason;

        if (availableBuffer >= LOW_RISK_MIN_BUFFER) {
            riskLevel = RiskLevel.LOW;
            riskScore = Math.max(5, Math.min(30, 45 - (availableBuffer / 2)));
            primaryReason = "Estimated buffer of " + availableBuffer + " minutes meets the LOW-risk demo threshold (30+ minutes).";
        } else if (availableBuffer >= MODERATE_RISK_MIN_BUFFER) {
            riskLevel = RiskLevel.MODERATE;
            riskScore = Math.min(69, Math.max(35, 70 - availableBuffer));
            primaryReason = "Tight transfer buffer of " + availableBuffer + " minutes falls in the MODERATE-risk demo range (10–29 minutes).";
            uncertaintyFlags.add("Even a minor additional delay or crowded footbridge could compress this buffer below 10 minutes.");
        } else if (availableBuffer >= 0) {
            riskLevel = RiskLevel.HIGH;
            riskScore = Math.min(92, Math.max(72, 92 - (availableBuffer * 2)));
            primaryReason = "Only " + availableBuffer + " minutes remain after transfer time (below 10-minute HIGH-risk demo threshold).";
            uncertaintyFlags.add("Connection window is extremely fragile; platform change time is not guaranteed.");
        } else {
            riskLevel = RiskLevel.HIGH;
            riskScore = Math.min(100, Math.max(93, 93 + Math.min(7, Math.abs(availableBuffer) / 5)));
            primaryReason = "Estimated transfer window has been exceeded by " + Math.abs(availableBuffer) + " minutes (negative buffer: " + availableBuffer + " min).";
            uncertaintyFlags.add("Based on current ETA and transfer time, passenger would reach the connecting platform after departure.");
        }

        if (stale) {
            riskScore = Math.min(100, riskScore + 5);
        }

        String formula = String.format(
            "Available Buffer = Departure (%s) - [ETA (%s) + Transfer (%d min)] = %d min",
            depStr, etaStr, transferMinutes, availableBuffer
        );

        return new RiskAssessment(
            journey.getId(),
            riskLevel,
            availableBuffer,
            bufferExceeded,
            riskScore,
            delayMinutes,
            transferMinutes,
            etaStr,
            depStr,
            formula,
            primaryReason,
            uncertaintyFlags,
            THRESHOLD_DISCLAIMER,
            freshnessStatus,
            ageMinutes,
            stale,
            now.toString()
        );
    }

    public static Integer calculateDelayMinutes(String scheduledArrival, String estimatedArrival) {
        if (isBlank(scheduledArrival) || isBlank(estimatedArrival)) return null;
        return computeDifferenceMinutes(scheduledArrival, estimatedArrival, null);
    }

    /**
     * Parses either ISO-8601 date-time strings or HH:mm local time strings and returns (end - start) in minutes.
     * For HH:mm inputs, if end is more than 12 hours earlier than start (overnight train),
     * rolls end forward by +24 hours and notes the assumption when uncertaintyFlags is supplied.
     */
    public static Integer computeDifferenceMinutes(String startStr, String endStr, List<String> uncertaintyFlags) {
        if (isBlank(startStr) || isBlank(endStr)) return null;
        String s = startStr.trim();
        String e = endStr.trim();

        // Attempt full ISO OffsetDateTime / Instant first
        Instant startInst = tryParseInstant(s);
        Instant endInst = tryParseInstant(e);
        if (startInst != null && endInst != null) {
            return (int) Duration.between(startInst, endInst).toMinutes();
        }

        // Attempt LocalDateTime
        LocalDateTime startLdt = tryParseLocalDateTime(s);
        LocalDateTime endLdt = tryParseLocalDateTime(e);
        if (startLdt != null && endLdt != null) {
            return (int) Duration.between(startLdt, endLdt).toMinutes();
        }

        // Attempt HH:mm / HH:mm:ss
        LocalTime startTime = tryParseLocalTime(s);
        LocalTime endTime = tryParseLocalTime(e);
        if (startTime != null && endTime != null) {
            int diff = (int) Duration.between(startTime, endTime).toMinutes();
            // Handle overnight crossing (e.g., 23:40 -> 00:30 = +50 min rather than -1390 min)
            if (diff < -720) {
                diff += 1440;
                if (uncertaintyFlags != null) {
                    uncertaintyFlags.add("Assumed overnight date rollover (+1 day) for connecting departure time.");
                }
            }
            return diff;
        }
        return null;
    }

    private static Instant tryParseInstant(String s) {
        try {
            return Instant.parse(s);
        } catch (DateTimeParseException ignored) {}
        try {
            return OffsetDateTime.parse(s).toInstant();
        } catch (DateTimeParseException ignored) {}
        return null;
    }

    private static LocalDateTime tryParseLocalDateTime(String s) {
        try {
            return LocalDateTime.parse(s, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
        } catch (DateTimeParseException ignored) {}
        return null;
    }

    private static LocalTime tryParseLocalTime(String s) {
        try {
            if (s.matches("^\\d{1,2}:\\d{2}(:\\d{2})?$")) {
                String normalized = s.length() == 4 ? "0" + s : s;
                return LocalTime.parse(normalized);
            }
        } catch (DateTimeParseException ignored) {}
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
