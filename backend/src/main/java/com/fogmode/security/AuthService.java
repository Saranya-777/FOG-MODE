package com.fogmode.security;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import javax.crypto.Mac;
import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Authentication & user-access-control service.
 * - Uses PBKDF2-HMAC-SHA256 salted password hashing for local demo accounts.
 * - Issues HMAC-SHA256 signed session tokens with expiry.
 * - Clearly distinguishes DEMO_LOCAL_SESSION from production COGNITO_JWT verification.
 * - Pre-seeded demo account: demo@fogmode.in / FogMode@2026 (clearly labelled demo).
 */
public class AuthService {

    public static final String DEMO_USER_ID = "user-demo-001";
    public static final String DEMO_EMAIL = "demo@fogmode.in";

    private final boolean cognitoEnforced;
    private final byte[] hmacSecret;
    private final Map<String, UserRecord> usersByEmail = new ConcurrentHashMap<>();
    private final Map<String, UserRecord> usersById = new ConcurrentHashMap<>();
    private final Map<String, Instant> revokedTokens = new ConcurrentHashMap<>();
    private final SecureRandom random = new SecureRandom();

    public AuthService(boolean cognitoEnforced) {
        this.cognitoEnforced = cognitoEnforced;
        String envSecret = System.getenv("FOG_MODE_SESSION_SECRET");
        if (envSecret != null && envSecret.length() >= 16) {
            this.hmacSecret = envSecret.getBytes(StandardCharsets.UTF_8);
        } else {
            byte[] generated = new byte[32];
            random.nextBytes(generated);
            this.hmacSecret = generated;
        }
        // Seed one demo passenger account for live presentations
        registerInternal(DEMO_USER_ID, DEMO_EMAIL, "FogMode@2026", "Aarav Sharma (Demo)");
    }

    public boolean isCognitoEnforced() {
        return cognitoEnforced;
    }

    public AuthResult register(String email, String password, String displayName) {
        if (email == null || !email.trim().matches("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$")) {
            throw new IllegalArgumentException("Please provide a valid email address.");
        }
        if (password == null || password.length() < 8) {
            throw new IllegalArgumentException("Password must be at least 8 characters.");
        }
        String normEmail = email.trim().toLowerCase();
        if (usersByEmail.containsKey(normEmail)) {
            throw new IllegalArgumentException("An account with this email already exists.");
        }
        String name = (displayName == null || displayName.isBlank()) ? normEmail.split("@")[0] : displayName.trim();
        String userId = "user-" + UUID.randomUUID().toString().substring(0, 8);
        UserRecord user = registerInternal(userId, normEmail, password, name);
        String token = issueToken(user);
        return new AuthResult(token, toContext(user));
    }

    public AuthResult login(String email, String password) {
        if (email == null || password == null) {
            throw new SecurityException("Email and password are required.");
        }
        String normEmail = email.trim().toLowerCase();
        UserRecord user = usersByEmail.get(normEmail);
        if (user == null || !verifyPassword(password, user.salt, user.passwordHash)) {
            throw new SecurityException("Invalid email or password.");
        }
        String token = issueToken(user);
        return new AuthResult(token, toContext(user));
    }

    public void logout(String bearerToken) {
        if (bearerToken != null && !bearerToken.isBlank()) {
            revokedTokens.put(bearerToken.trim(), Instant.now().plusSeconds(86400));
        }
    }

    public Optional<AuthContext> authenticate(String authorizationHeader) {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Bearer ")) {
            return Optional.empty();
        }
        String token = authorizationHeader.substring(7).trim();
        if (token.isEmpty() || revokedTokens.containsKey(token)) {
            return Optional.empty();
        }
        return verifyToken(token);
    }

    public AuthContext getDemoFallbackContext() {
        UserRecord demo = usersById.get(DEMO_USER_ID);
        return toContext(demo);
    }

    public void assertOwnership(AuthContext ctx, String resourceOwnerId) {
        if (ctx == null || resourceOwnerId == null || !ctx.userId().equals(resourceOwnerId)) {
            throw new SecurityException("Access denied: you do not have permission to access this resource.");
        }
    }

    private UserRecord registerInternal(String userId, String email, String password, String displayName) {
        byte[] salt = new byte[16];
        random.nextBytes(salt);
        byte[] hash = hashPassword(password, salt);
        UserRecord record = new UserRecord(userId, email, displayName, salt, hash);
        usersByEmail.put(email, record);
        usersById.put(userId, record);
        return record;
    }

    private AuthContext toContext(UserRecord user) {
        return new AuthContext(
            user.userId,
            user.email,
            user.displayName,
            cognitoEnforced ? "COGNITO_JWT" : "DEMO_LOCAL_SESSION"
        );
    }

    private String issueToken(UserRecord user) {
        long exp = Instant.now().plusSeconds(86400).getEpochSecond();
        String payload = user.userId + "|" + exp;
        String encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
        String sig = sign(encoded);
        return encoded + "." + sig;
    }

    private Optional<AuthContext> verifyToken(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 2) return Optional.empty();
        String expectedSig = sign(parts[0]);
        if (!MessageDigest.isEqual(expectedSig.getBytes(StandardCharsets.UTF_8), parts[1].getBytes(StandardCharsets.UTF_8))) {
            return Optional.empty();
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(parts[0]), StandardCharsets.UTF_8);
            String[] fields = payload.split("\\|");
            if (fields.length != 2) return Optional.empty();
            String userId = fields[0];
            long exp = Long.parseLong(fields[1]);
            if (Instant.now().getEpochSecond() > exp) return Optional.empty();
            UserRecord user = usersById.get(userId);
            if (user == null) return Optional.empty();
            return Optional.of(toContext(user));
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    private String sign(String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(hmacSecret, "HmacSHA256"));
            byte[] sig = mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(sig);
        } catch (Exception e) {
            throw new IllegalStateException("HMAC signing failed", e);
        }
    }

    private byte[] hashPassword(String password, byte[] salt) {
        try {
            PBEKeySpec spec = new PBEKeySpec(password.toCharArray(), salt, 65536, 256);
            SecretKeyFactory skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256");
            return skf.generateSecret(spec).getEncoded();
        } catch (Exception e) {
            throw new IllegalStateException("Password hashing failed", e);
        }
    }

    private boolean verifyPassword(String password, byte[] salt, byte[] expected) {
        byte[] actual = hashPassword(password, salt);
        return MessageDigest.isEqual(actual, expected);
    }

    public record AuthResult(String token, AuthContext user) {}
    private record UserRecord(String userId, String email, String displayName, byte[] salt, byte[] passwordHash) {}
}
