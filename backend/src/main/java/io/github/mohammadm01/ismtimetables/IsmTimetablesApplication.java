package io.github.mohammadm01.ismtimetables;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

/**
 * Entry point for the iSM Timetables Modular Monolith backend.
 */
@SpringBootApplication
@ConfigurationPropertiesScan
public class IsmTimetablesApplication {

    public static void main(String[] args) {
        SpringApplication.run(IsmTimetablesApplication.class, args);
    }
}
