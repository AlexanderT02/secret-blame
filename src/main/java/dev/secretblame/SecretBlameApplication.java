package dev.secretblame;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/** Records who changed which Secret key, and when. Never stores values. */
@SpringBootApplication
@ConfigurationPropertiesScan
public class SecretBlameApplication {

    public static void main(String[] args) {
        SpringApplication.run(SecretBlameApplication.class, args);
    }
}
