package com.fogmode.model;

import com.fogmode.json.MiniJson;
import java.util.List;
import java.util.Map;

public record PageResult<T>(
    List<T> items,
    int limit,
    String nextCursor,
    int totalCount
) {
    public Map<String, Object> toMap(List<Map<String, Object>> serializedItems) {
        Map<String, Object> m = MiniJson.object();
        m.put("items", serializedItems);
        m.put("limit", limit);
        m.put("nextCursor", nextCursor);
        m.put("totalCount", totalCount);
        m.put("hasMore", nextCursor != null && !nextCursor.isBlank());
        return m;
    }
}
