package io.github.mohammadm01.ismtimetables.identity.infrastructure;

import java.util.HashMap;
import java.util.Map;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

/**
 * Configures adaptive Argon2id password hashing via Spring Security's
 * {@link DelegatingPasswordEncoder} so future algorithm upgrades remain seamless.
 */
@Configuration
public class PasswordConfig {

    public static final String ARGON2ID_ENCODING_ID = "argon2id";

    @Bean
    PasswordEncoder passwordEncoder(AuthProperties props) {
        AuthProperties.Argon2Settings cfg = props.argon2();
        Argon2PasswordEncoder argon2 = new Argon2PasswordEncoder(
                cfg.saltLength(),
                cfg.hashLength(),
                cfg.parallelism(),
                cfg.memoryKib(),
                cfg.iterations()
        );
        Map<String, PasswordEncoder> encoders = new HashMap<>();
        encoders.put(ARGON2ID_ENCODING_ID, argon2);
        return new DelegatingPasswordEncoder(ARGON2ID_ENCODING_ID, encoders);
    }
}
