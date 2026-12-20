package dev.secretblame.config;

import dev.secretblame.fingerprint.Fingerprinter;
import dev.secretblame.kube.KubeRevisionStore;
import dev.secretblame.recorder.RevisionStore;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import tools.jackson.databind.json.JsonMapper;

import java.nio.charset.StandardCharsets;
import java.time.Clock;

@Configuration(proxyBeanMethods = false)
public class AppConfig {

    @Bean
    Fingerprinter fingerprinter(SecretBlameProperties props) {
        if (props.hmacKey() == null) {
            throw new IllegalStateException("SECRETBLAME_HMAC_KEY is not set");
        }
        return new Fingerprinter(props.hmacKey().getBytes(StandardCharsets.UTF_8));
    }

    @Bean
    @Profile("!local")
    RevisionStore revisionStore(JsonMapper jsonMapper) throws Exception {
        return KubeRevisionStore.inCluster(jsonMapper::writeValueAsString);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }
}
