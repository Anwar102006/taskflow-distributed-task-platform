package com.taskflow.application;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

@DisplayName("ApiKeyCryptoService Cryptographic Verification")
class ApiKeyCryptoServiceTests {

    private final ApiKeyCryptoService cryptoService = new ApiKeyCryptoService();

    @Test
    @DisplayName("Generated key material conforms to format, 128-bit salt, SHA-256 hash, and redacts toString")
    void generatesAndVerifiesKeyMaterial() {
        ApiKeyCryptoService.GeneratedKeyMaterial material = cryptoService.generateKeyMaterial();

        assertThat(material.keyPrefix()).matches("^[0-9a-f]{12}$");
        assertThat(material.salt()).matches("^[0-9a-f]{32}$");
        assertThat(material.secretHash()).matches("^[0-9a-f]{64}$");
        assertThat(material.rawApiKey()).startsWith("tf_live_" + material.keyPrefix() + "_");
        assertThat(material.toString()).doesNotContain(material.rawApiKey());
        assertThat(material.toString()).doesNotContain(material.secretHash());

        Optional<ApiKeyCryptoService.ParsedApiKey> parsed = cryptoService.parseRawKey(material.rawApiKey());
        assertThat(parsed).isPresent();
        assertThat(parsed.get().keyPrefix()).isEqualTo(material.keyPrefix());
        assertThat(parsed.get().toString()).doesNotContain(parsed.get().secretToken());

        assertThat(cryptoService.verifySecret(material.salt(), parsed.get().secretToken(), material.secretHash()))
                .isTrue();
        assertThat(cryptoService.verifySecret(material.salt(), parsed.get().secretToken() + "x", material.secretHash()))
                .isFalse();
    }

    @Test
    @DisplayName("Parser accepts Base64URL secrets containing underscores and hyphens and rejects malformed keys")
    void parserHandlesBase64UrlDelimitersStrictly() {
        String rawWithUnderscore = "tf_live_0123456789ab_abc_DEF-123_4567890abcdef_GHI-12345678";
        Optional<ApiKeyCryptoService.ParsedApiKey> parsed = cryptoService.parseRawKey(rawWithUnderscore);

        assertThat(parsed).isPresent();
        assertThat(parsed.get().keyPrefix()).isEqualTo("0123456789ab");
        assertThat(parsed.get().secretToken()).isEqualTo("abc_DEF-123_4567890abcdef_GHI-12345678");

        assertThat(cryptoService.parseRawKey(null)).isEmpty();
        assertThat(cryptoService.parseRawKey("")).isEmpty();
        assertThat(cryptoService.parseRawKey("tf_test_0123456789ab_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")).isEmpty();
        assertThat(cryptoService.parseRawKey("tf_live_0123456789ab_short")).isEmpty();
        assertThat(cryptoService.parseRawKey("tf_live_ZZZZZZZZZZZZ_aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")).isEmpty();
        assertThat(cryptoService.parseRawKey("tf_live_0123456789ab-aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")).isEmpty();
    }

    @Test
    @DisplayName("Tampered or malformed stored digest returns false safely without throwing")
    void tamperedStoredHashReturnsFalse() {
        ApiKeyCryptoService.GeneratedKeyMaterial material = cryptoService.generateKeyMaterial();
        ApiKeyCryptoService.ParsedApiKey parsed = cryptoService.parseRawKey(material.rawApiKey()).orElseThrow();

        assertThat(cryptoService.verifySecret(material.salt(), parsed.secretToken(), "not-hex")).isFalse();
        assertThat(cryptoService.verifySecret(material.salt(), parsed.secretToken(), "0".repeat(64))).isFalse();
        assertThat(cryptoService.performDummyVerification(parsed.secretToken())).isFalse();
    }
}

