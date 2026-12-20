package dev.secretblame.retention;

import dev.secretblame.config.SecretBlameProperties;
import dev.secretblame.recorder.RevisionStore;
import dev.secretblame.recorder.StoredRevision;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.scheduling.annotation.SchedulingConfigurer;
import org.springframework.scheduling.config.FixedDelayTask;
import org.springframework.scheduling.config.ScheduledTaskRegistrar;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.List;

/**
 * Periodically deletes expired revisions. Safe to run on every replica at once:
 * deleting a revision that another replica already removed is a no-op.
 */
@Component
@ConditionalOnBooleanProperty(name = "secretblame.retention.enabled", matchIfMissing = true)
public class RetentionJob implements SchedulingConfigurer {

    private static final Logger log = LoggerFactory.getLogger(RetentionJob.class);

    private final RevisionStore store;
    private final RetentionPolicy policy;
    private final SecretBlameProperties.Retention config;
    private final Clock clock;

    public RetentionJob(RevisionStore store, SecretBlameProperties props, Clock clock) {
        this.store = store;
        this.config = props.retention();
        this.policy = new RetentionPolicy(config.keep(), config.maxAge());
        this.clock = clock;
    }

    @Override
    public void configureTasks(ScheduledTaskRegistrar registrar) {
        registrar.addFixedDelayTask(new FixedDelayTask(this::run, config.interval(), config.initialDelay()));
    }

    /** Returns the number of deleted revisions. Never throws. */
    public int run() {
        List<StoredRevision> expired;
        try {
            expired = policy.expired(store.list(), clock.instant());
        } catch (Exception e) {
            log.warn("retention: listing revisions failed", e);
            return 0;
        }
        int deleted = 0;
        for (StoredRevision r : expired) {
            try {
                store.delete(r);
                deleted++;
            } catch (Exception e) {
                log.warn("retention: deleting {}/{} failed", r.namespace(), r.name(), e);
            }
        }
        if (deleted > 0) {
            log.info("retention: deleted {} expired revisions", deleted);
        }
        return deleted;
    }
}
