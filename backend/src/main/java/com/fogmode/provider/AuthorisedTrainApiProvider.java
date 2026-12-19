package com.fogmode.provider;

import com.fogmode.model.TrainStatus;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Integration adapter for an authorised, licensed train-running-status API.
 * Intentionally does NOT invent Indian Railways endpoints and does NOT scrape websites.
 * Requires explicit TRAIN_API_BASE_URL and TRAIN_API_KEY configuration from an approved provider.
 */
public class AuthorisedTrainApiProvider implements TrainDataProvider {

    public static final String PROVIDER_NAME = "AUTHORISED_API";

    private final String baseUrl;
    private final String apiKey;
    private final TrainDataValidator validator;
    private volatile HttpClient httpClient;

    public AuthorisedTrainApiProvider(String baseUrl, String apiKey, TrainDataValidator validator) {
        this.baseUrl = baseUrl == null ? "" : baseUrl.trim();
        this.apiKey = apiKey == null ? "" : apiKey.trim();
        this.validator = validator;
    }

    private HttpClient client() {
        HttpClient existing = this.httpClient;
        if (existing == null) {
            existing = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();
            this.httpClient = existing;
        }
        return existing;
    }

    @Override
    public String getProviderName() {
        return PROVIDER_NAME;
    }

    @Override
    public boolean isSimulated() {
        return false;
    }

    public boolean isConfigured() {
        return !baseUrl.isBlank() && !apiKey.isBlank();
    }

    @Override
    public Optional<TrainStatus> fetchTrainStatus(
        String trainNumber,
        String station,
        String fallbackScheduledArrival,
        String fallbackEstimatedArrival,
        String lastUpdatedOverride
    ) {
        if (!isConfigured()) {
            throw new ProviderUnavailableException(
                PROVIDER_NAME,
                "Authorised train-status API is not configured. Set TRAIN_API_BASE_URL and TRAIN_API_KEY from a licensed provider, or switch TRAIN_DATA_PROVIDER=SIMULATED."
            );
        }
        if (!validator.isValidTrainNumber(trainNumber)) {
            throw new IllegalArgumentException("Invalid train number for authorised API query: " + trainNumber);
        }
        try {
            String normalizedBase = baseUrl.endsWith("/") ? baseUrl.substring(0, baseUrl.length() - 1) : baseUrl;
            // Provider-neutral contract path — configure your licensed vendor's adapter URL mapping.
            URI uri = URI.create(normalizedBase + "/status?trainNumber=" + trainNumber.trim()
                + "&station=" + java.net.URLEncoder.encode(station == null ? "" : station, java.nio.charset.StandardCharsets.UTF_8));
            HttpRequest request = HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(12))
                .header("Authorization", "Bearer " + apiKey)
                .header("Accept", "application/json")
                .GET()
                .build();
            HttpResponse<String> response = client().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ProviderUnavailableException(
                    PROVIDER_NAME,
                    "Authorised API returned HTTP " + response.statusCode()
                );
            }
            // Vendor response mapping hook: implement per licensed provider schema contract.
            throw new ProviderUnavailableException(
                PROVIDER_NAME,
                "HTTP " + response.statusCode() + " received; map vendor JSON schema in AuthorisedTrainApiProvider before enabling live ingestion."
            );
        } catch (ProviderUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderUnavailableException(PROVIDER_NAME, "Failed to reach authorised train API: " + e.getMessage(), e);
        }
    }

    @Override
    public List<Map<String, Object>> getJourneyPresets() {
        return List.of();
    }
}
