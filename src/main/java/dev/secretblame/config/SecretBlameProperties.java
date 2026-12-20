package dev.secretblame.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param hmacKey key for value fingerprints, at least 32 bytes.
 *                Set via env SECRETBLAME_HMAC_KEY.
 */
@ConfigurationProperties("secretblame")
public record SecretBlameProperties(String hmacKey) {
}
