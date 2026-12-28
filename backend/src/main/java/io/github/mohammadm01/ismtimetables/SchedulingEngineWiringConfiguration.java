package io.github.mohammadm01.ismtimetables;

import io.github.mohammadm01.ismtimetables.scheduler.application.SchedulingEngine;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Root composition wiring connecting the {@code generation} module strictly to the
 * {@link SchedulingEngine} application port without creating a compile-time dependency
 * from {@code generation} onto {@code scheduler.infrastructure.ortools}.
 */
@Configuration
public class SchedulingEngineWiringConfiguration {

    @Bean
    public SchedulingEngine schedulingEngine() {
        return new CpSatSchedulingEngine();
    }
}
