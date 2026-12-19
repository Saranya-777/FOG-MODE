package com.fogmode.aws;

import com.fogmode.json.MiniJson;
import com.fogmode.model.AlertRecord;
import com.fogmode.model.Journey;
import com.fogmode.model.PageResult;
import com.fogmode.model.RiskAssessment;
import com.fogmode.model.TrainStatus;
import com.fogmode.store.JourneyRepository;
import com.fogmode.store.RepositoryException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.DynamoDbClientBuilder;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemRequest;
import software.amazon.awssdk.services.dynamodb.model.DescribeTableRequest;
import software.amazon.awssdk.services.dynamodb.model.GetItemRequest;
import software.amazon.awssdk.services.dynamodb.model.PutItemRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryRequest;
import software.amazon.awssdk.services.dynamodb.model.QueryResponse;

/**
 * Production Amazon DynamoDB single-table repository implementation (AWS SDK v2).
 * Supports both AWS cloud DynamoDB and LocalStack via DYNAMODB_ENDPOINT_URL.
 *
 * Key design:
 *  - Journey:    PK = USER#<userId>,      SK = JOURNEY#<createdAt>#<journeyId>
 *  - Lookup idx: PK = JOURNEY#<journeyId>, SK = META
 *  - Assessment: PK = JOURNEY#<journeyId>, SK = ASSESSMENT#<timestamp>
 *  - Alert:      PK = JOURNEY#<journeyId>, SK = ALERT#<timestamp>#<alertId>
 *  - Train:      PK = TRAIN#<trainNumber>, SK = UPDATE#<timestamp>
 *  - Settings:   PK = USER#<userId>,       SK = SETTINGS
 */
public class DynamoDbJourneyRepository implements JourneyRepository {

    private final DynamoDbClient client;
    private final String tableName;

    public DynamoDbJourneyRepository(String tableName, String region, String endpointOverride) {
        this.tableName = tableName;
        DynamoDbClientBuilder builder = DynamoDbClient.builder()
            .httpClient(UrlConnectionHttpClient.create())
            .region(Region.of(region == null || region.isBlank() ? "ap-south-1" : region));
        if (endpointOverride != null && !endpointOverride.isBlank()) {
            builder.endpointOverride(URI.create(endpointOverride.trim()));
        }
        this.client = builder.build();
    }

    @Override
    public Journey saveJourney(Journey journey) {
        try {
            String json = MiniJson.stringify(journey.toMap());
            Map<String, AttributeValue> metaItem = new HashMap<>();
            metaItem.put("PK", s("JOURNEY#" + journey.getId()));
            metaItem.put("SK", s("META"));
            metaItem.put("entityType", s("JOURNEY"));
            metaItem.put("userId", s(journey.getUserId()));
            metaItem.put("createdAt", s(journey.getCreatedAt()));
            metaItem.put("payload", s(json));
            client.putItem(PutItemRequest.builder().tableName(tableName).item(metaItem).build());

            Map<String, AttributeValue> userIdx = new HashMap<>();
            userIdx.put("PK", s("USER#" + journey.getUserId()));
            userIdx.put("SK", s("JOURNEY#" + journey.getCreatedAt() + "#" + journey.getId()));
            userIdx.put("entityType", s("JOURNEY_INDEX"));
            userIdx.put("journeyId", s(journey.getId()));
            userIdx.put("payload", s(json));
            client.putItem(PutItemRequest.builder().tableName(tableName).item(userIdx).build());
            return journey;
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB saveJourney failed: " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<Journey> findJourneyById(String journeyId) {
        try {
            Map<String, AttributeValue> key = Map.of(
                "PK", s("JOURNEY#" + journeyId),
                "SK", s("META")
            );
            Map<String, AttributeValue> item = client.getItem(
                GetItemRequest.builder().tableName(tableName).key(key).build()
            ).item();
            if (item == null || item.isEmpty() || !item.containsKey("payload")) {
                return Optional.empty();
            }
            return Optional.of(Journey.fromMap(MiniJson.parseObject(item.get("payload").s())));
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB findJourneyById failed: " + e.getMessage(), e);
        }
    }

    @Override
    public PageResult<Journey> listJourneysByUser(String userId, int limit, String cursor, String riskFilter) {
        try {
            int safeLimit = Math.max(1, Math.min(100, limit));
            QueryRequest req = QueryRequest.builder()
                .tableName(tableName)
                .keyConditionExpression("PK = :pk AND begins_with(SK, :prefix)")
                .expressionAttributeValues(Map.of(
                    ":pk", s("USER#" + userId),
                    ":prefix", s("JOURNEY#")
                ))
                .scanIndexForward(false)
                .build();
            QueryResponse res = client.query(req);
            List<Journey> all = new ArrayList<>();
            for (Map<String, AttributeValue> item : res.items()) {
                if (item.containsKey("payload")) {
                    Journey j = Journey.fromMap(MiniJson.parseObject(item.get("payload").s()));
                    if (matchesFilter(j, riskFilter)) all.add(j);
                }
            }
            int offset = decodeOffset(cursor);
            int end = Math.min(all.size(), offset + safeLimit);
            List<Journey> slice = offset >= all.size() ? List.of() : all.subList(offset, end);
            String nextCursor = end < all.size()
                ? Base64.getUrlEncoder().withoutPadding().encodeToString(("offset:" + end).getBytes(StandardCharsets.UTF_8))
                : null;
            return new PageResult<>(slice, safeLimit, nextCursor, all.size());
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB listJourneysByUser failed: " + e.getMessage(), e);
        }
    }

    @Override
    public boolean deleteJourney(String journeyId, String userId) {
        try {
            Optional<Journey> existing = findJourneyById(journeyId);
            if (existing.isEmpty() || !userId.equals(existing.get().getUserId())) return false;
            Journey j = existing.get();
            client.deleteItem(DeleteItemRequest.builder().tableName(tableName)
                .key(Map.of("PK", s("JOURNEY#" + journeyId), "SK", s("META"))).build());
            client.deleteItem(DeleteItemRequest.builder().tableName(tableName)
                .key(Map.of("PK", s("USER#" + userId), "SK", s("JOURNEY#" + j.getCreatedAt() + "#" + journeyId))).build());
            return true;
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB deleteJourney failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void saveRiskAssessment(String journeyId, RiskAssessment assessment, Map<String, Object> agentBundle) {
        try {
            Map<String, Object> payload = MiniJson.object();
            payload.put("assessment", assessment.toMap());
            payload.put("agentAnalysis", agentBundle);
            client.putItem(PutItemRequest.builder().tableName(tableName).item(Map.of(
                "PK", s("JOURNEY#" + journeyId),
                "SK", s("ASSESSMENT#" + assessment.assessedAt()),
                "entityType", s("RISK_ASSESSMENT"),
                "payload", s(MiniJson.stringify(payload))
            )).build());
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB saveRiskAssessment failed: " + e.getMessage(), e);
        }
    }

    @Override
    public void saveTrainUpdate(TrainStatus status) {
        try {
            client.putItem(PutItemRequest.builder().tableName(tableName).item(Map.of(
                "PK", s("TRAIN#" + status.trainNumber()),
                "SK", s("UPDATE#" + status.lastUpdated()),
                "entityType", s("TRAIN_UPDATE"),
                "payload", s(MiniJson.stringify(status.toMap()))
            )).build());
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB saveTrainUpdate failed: " + e.getMessage(), e);
        }
    }

    @Override
    public AlertRecord saveAlert(AlertRecord alert) {
        try {
            client.putItem(PutItemRequest.builder().tableName(tableName).item(Map.of(
                "PK", s("JOURNEY#" + alert.journeyId()),
                "SK", s("ALERT#" + alert.createdAt() + "#" + alert.id()),
                "entityType", s("ALERT"),
                "payload", s(MiniJson.stringify(alert.toMap()))
            )).build());
            return alert;
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB saveAlert failed: " + e.getMessage(), e);
        }
    }

    @Override
    public List<AlertRecord> listAlertsByJourney(String journeyId) {
        try {
            QueryResponse res = client.query(QueryRequest.builder()
                .tableName(tableName)
                .keyConditionExpression("PK = :pk AND begins_with(SK, :prefix)")
                .expressionAttributeValues(Map.of(
                    ":pk", s("JOURNEY#" + journeyId),
                    ":prefix", s("ALERT#")
                ))
                .scanIndexForward(false)
                .build());
            List<AlertRecord> result = new ArrayList<>();
            for (Map<String, AttributeValue> item : res.items()) {
                if (item.containsKey("payload")) {
                    result.add(AlertRecord.fromMap(MiniJson.parseObject(item.get("payload").s())));
                }
            }
            result.sort(Comparator.comparing(AlertRecord::createdAt, Comparator.reverseOrder()));
            return result;
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB listAlertsByJourney failed: " + e.getMessage(), e);
        }
    }

    @Override
    public Optional<AlertRecord> acknowledgeAlert(String journeyId, String alertId, String userId) {
        for (AlertRecord a : listAlertsByJourney(journeyId)) {
            if (a.id().equals(alertId) && userId.equals(a.userId())) {
                AlertRecord updated = a.withAcknowledged(true);
                saveAlert(updated);
                return Optional.of(updated);
            }
        }
        return Optional.empty();
    }

    @Override
    public Map<String, Object> getUserSettings(String userId) {
        try {
            Map<String, AttributeValue> item = client.getItem(GetItemRequest.builder()
                .tableName(tableName)
                .key(Map.of("PK", s("USER#" + userId), "SK", s("SETTINGS")))
                .build()).item();
            if (item == null || !item.containsKey("payload")) {
                Map<String, Object> defaults = MiniJson.object();
                defaults.put("defaultTransferTimeMinutes", 15);
                defaults.put("staleThresholdMinutes", 15);
                defaults.put("alertsEnabled", true);
                return defaults;
            }
            return MiniJson.parseObject(item.get("payload").s());
        } catch (Exception e) {
            throw new RepositoryException("DynamoDB getUserSettings failed: " + e.getMessage(), e);
        }
    }

    @Override
    public Map<String, Object> saveUserSettings(String userId, Map<String, Object> settings) {
        Map<String, Object> merged = getUserSettings(userId);
        merged.putAll(settings);
        client.putItem(PutItemRequest.builder().tableName(tableName).item(Map.of(
            "PK", s("USER#" + userId),
            "SK", s("SETTINGS"),
            "entityType", s("SETTINGS"),
            "payload", s(MiniJson.stringify(merged))
        )).build());
        return merged;
    }

    @Override
    public boolean isHealthy() {
        try {
            client.describeTable(DescribeTableRequest.builder().tableName(tableName).build());
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    @Override
    public String getBackendName() {
        return "AMAZON_DYNAMODB (" + tableName + ")";
    }

    private boolean matchesFilter(Journey j, String filter) {
        if (filter == null || filter.isBlank() || "ALL".equalsIgnoreCase(filter)) return true;
        Map<String, Object> ra = j.getLatestRiskAssessment();
        if (ra == null) return "UNANALYZED".equalsIgnoreCase(filter);
        if ("NEGATIVE".equalsIgnoreCase(filter)) {
            return Boolean.TRUE.equals(MiniJson.getBoolean(ra, "bufferExceeded"));
        }
        return filter.equalsIgnoreCase(MiniJson.getString(ra, "riskLevel"));
    }

    private int decodeOffset(String cursor) {
        if (cursor == null || cursor.isBlank()) return 0;
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            if (raw.startsWith("offset:")) return Math.max(0, Integer.parseInt(raw.substring(7)));
        } catch (Exception ignored) {}
        return 0;
    }

    private static AttributeValue s(String val) {
        return AttributeValue.builder().s(val == null ? "" : val).build();
    }
}
