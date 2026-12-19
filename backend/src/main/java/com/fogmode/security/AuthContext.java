package com.fogmode.security;

import com.fogmode.json.MiniJson;
import java.util.Map;

public record AuthContext(
    String userId,
    String email,
    String displayName,
    String authMode
) {
    public Map<String, Object> toMap() {
        Map<String, Object> m = MiniJson.object();
        m.put("userId", userId);
        m.put("email", email);
        m.put("displayName", displayName);
        m.put("authMode", authMode);
        m.put("cognitoEnforced", "COGNITO_JWT".equals(authMode));
        return m;
    }
}
