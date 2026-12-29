package io.github.mohammadm01.ismtimetables.schoolimport.infrastructure;

import io.github.mohammadm01.ismtimetables.schoolimport.domain.ImportSecurityLimits;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(ImportSecurityLimits.class)
public class ImportConfig {
}
