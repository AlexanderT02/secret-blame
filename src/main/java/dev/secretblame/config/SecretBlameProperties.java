package dev.secretblame.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

import java.time.Duration;

/**
 * @param hmacKey   key for value fingerprints, at least 32 bytes. Set via env SECRETBLAME_HMAC_KEY.
 * @param retention how long revisions are kept
 */
@ConfigurationProperties("secretblame")
public record SecretBlameProperties(String hmacKey, @DefaultValue Retention retention) {

    /**
     * @param enabled      run the retention job
     * @param keep         revisions kept per Secret
     * @param maxAge       revisions older than this are deleted (the newest per Secret is always kept)
     * @param interval     time between runs
     * @param initialDelay time before the first run after startup
     */
    public record Retention(
            @DefaultValue("true") boolean enabled,
            @DefaultValue("100") int keep,
            @DefaultValue("365d") Duration maxAge,
            @DefaultValue("1h") Duration interval,
            @DefaultValue("5m") Duration initialDelay) {
    }
}
