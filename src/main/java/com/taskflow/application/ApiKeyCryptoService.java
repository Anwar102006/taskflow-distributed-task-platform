package com.taskflow.application;

import org.springframework.stereotype.Service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Cryptographic operations for TaskFlow API keys:
 * <ul>
 *   <li>Format: {@code tf_live_<12-hex-prefix>_<32-byte-base64url-secret>}</li>
 *   <li>Salt: 128-bit random salt (32 lowercase hex characters)</li>
 *   <li>Digest: SHA-256 of {@code salt || secretToken} (64 lowercase hex characters)</li>
 *   <li>Verification: constant-time {@link MessageDigest#isEqual(byte[], byte[])}</li>
 * </ul>
 */
@Service
public class ApiKeyCryptoService {

    public static final String KEY_TYPE_PREFIX = "tf_live_";
    private static final int KEY_PREFIX_RANDOM_BYTES = 6;   // 12 hex characters
    private static final int SECRET_RANDOM_BYTES = 32;      // 256-bit entropy
    private static final int SALT_RANDOM_BYTES = 16;        // 128-bit salt (32 hex chars)
    private static final Pattern HEX_PREFIX_PATTERN = Pattern.compile("^[0-9a-f]{12}$");
    private static final Pattern SECRET_TOKEN_PATTERN = Pattern.compile("^[A-Za-z0-9_-]{32,128}$");
    private static final Pattern HEX_64_PATTERN = Pattern.compile("^[0-9a-f]{64}$");

    private static final String DUMMY_SALT = "00000000000000000000000000000000";
    private static final byte[] DUMMY_DIGEST = sha256Bytes(DUMMY_SALT, "dummy-secret-token-for-constant-time-verification");

    private final SecureRandom secureRandom;
    private final HexFormat hexFormat = HexFormat.of();
    private final Base64.Encoder base64UrlNoPad = Base64.getUrlEncoder().withoutPadding();

    public ApiKeyCryptoService() {
        this.secureRandom = new SecureRandom();
    }

    public record GeneratedKeyMaterial(
            String rawApiKey,
            String keyPrefix,
            String salt,
            String secretHash
    ) {
        @Override
        public String toString() {
            return "GeneratedKeyMaterial[keyPrefix=" + keyPrefix + ", rawApiKey=REDACTED, secretHash=REDACTED]";
        }
    }

    public record ParsedApiKey(String keyPrefix, String secretToken) {
        @Override
        public String toString() {
            return "ParsedApiKey[keyPrefix=" + keyPrefix + ", secretToken=REDACTED]";
        }
    }

    /**
     * Generates fresh cryptographic key material for a new API key.
     */
    public GeneratedKeyMaterial generateKeyMaterial() {
        byte[] prefixBytes = new byte[KEY_PREFIX_RANDOM_BYTES];
        byte[] secretBytes = new byte[SECRET_RANDOM_BYTES];
        byte[] saltBytes = new byte[SALT_RANDOM_BYTES];

        secureRandom.nextBytes(prefixBytes);
        secureRandom.nextBytes(secretBytes);
        secureRandom.nextBytes(saltBytes);

        String keyPrefix = hexFormat.formatHex(prefixBytes);
        String secretToken = base64UrlNoPad.encodeToString(secretBytes);
        String salt = hexFormat.formatHex(saltBytes);
        String secretHash = hashSecret(salt, secretToken);
        String rawApiKey = KEY_TYPE_PREFIX + keyPrefix + "_" + secretToken;

        return new GeneratedKeyMaterial(rawApiKey, keyPrefix, salt, secretHash);
    }

    /**
     * Parses a raw {@code X-API-Key} header value strictly without revealing secrets on failure.
     * Note: Base64URL secrets may contain '_', so delimiter parsing slices right after the 12-char prefix.
     */
    public Optional<ParsedApiKey> parseRawKey(String rawApiKey) {
        if (rawApiKey == null || rawApiKey.isBlank() || !rawApiKey.startsWith(KEY_TYPE_PREFIX)) {
            return Optional.empty();
        }
        String remainder = rawApiKey.substring(KEY_TYPE_PREFIX.length());
        // Minimum: 12 hex prefix + '_' + 32 chars secret
        if (remainder.length() < 12 + 1 + 32 || remainder.charAt(12) != '_') {
            return Optional.empty();
        }
        String keyPrefix = remainder.substring(0, 12);
        String secretToken = remainder.substring(13);

        if (!HEX_PREFIX_PATTERN.matcher(keyPrefix).matches()
                || !SECRET_TOKEN_PATTERN.matcher(secretToken).matches()) {
            return Optional.empty();
        }
        return Optional.of(new ParsedApiKey(keyPrefix, secretToken));
    }

    /**
     * Computes SHA-256 hex digest of {@code salt || secretToken}.
     */
    public String hashSecret(String salt, String secretToken) {
        return hexFormat.formatHex(sha256Bytes(salt, secretToken));
    }

    /**
     * Verifies candidate secret against persisted salt and SHA-256 hex digest using constant-time comparison.
     */
    public boolean verifySecret(String salt, String candidateSecretToken, String expectedSecretHashHex) {
        if (salt == null || candidateSecretToken == null || expectedSecretHashHex == null
                || !HEX_64_PATTERN.matcher(expectedSecretHashHex).matches()) {
            performDummyVerification(candidateSecretToken != null ? candidateSecretToken : "");
            return false;
        }
        byte[] computedDigest = sha256Bytes(salt, candidateSecretToken);
        byte[] expectedDigest = hexFormat.parseHex(expectedSecretHashHex);
        return MessageDigest.isEqual(computedDigest, expectedDigest);
    }

    /**
     * Executes a dummy SHA-256 calculation and constant-time comparison when no active prefix matches,
     * reducing timing side channels that could leak prefix existence.
     */
    public boolean performDummyVerification(String candidateSecretToken) {
        String safeToken = candidateSecretToken != null ? candidateSecretToken : "";
        byte[] computed = sha256Bytes(DUMMY_SALT, safeToken);
        return MessageDigest.isEqual(computed, DUMMY_DIGEST);
    }

    private static byte[] sha256Bytes(String salt, String secretToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] input = (salt + secretToken).getBytes(StandardCharsets.UTF_8);
            return digest.digest(input);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 MessageDigest algorithm unavailable", ex);
        }
    }
}

