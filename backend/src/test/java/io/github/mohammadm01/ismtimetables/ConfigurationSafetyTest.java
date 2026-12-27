package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.mohammadm01.ismtimetables.config.AppProperties;
import io.github.mohammadm01.ismtimetables.config.CorrelationIdFilter;
import io.github.mohammadm01.ismtimetables.config.GlobalExceptionHandler;
import jakarta.servlet.FilterChain;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.validation.autoconfigure.ValidationAutoConfiguration;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Unit/context tests for configuration fail-fast validation, error redaction,
 * correlation ID sanitization, and profile isolation (checks #16, #17, #18).
 */
class ConfigurationSafetyTest {

    private final ApplicationContextRunner propertiesRunner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(ValidationAutoConfiguration.class))
            .withUserConfiguration(PropsTestConfig.class);

    // Check #16: Missing required configuration fails safely at startup
    @Test
    void missingRequiredAppPropertiesFailStartupValidation() {
        propertiesRunner.run(context -> {
            assertThat(context).hasFailed();
            assertThat(context.getStartupFailure()).isNotNull();
            assertThat(context.getStartupFailure().getMessage())
                    .doesNotContain("password=");
        });
    }

    @Test
    void invalidEnvironmentValueFailsStartupValidation() {
        propertiesRunner
                .withPropertyValues(
                        "ism.app.environment=not-a-valid-env",
                        "ism.app.database-schema=ism_app"
                )
                .run(context -> assertThat(context).hasFailed());
    }

    @Test
    void validAppPropertiesBindCleanly() {
        propertiesRunner
                .withPropertyValues(
                        "ism.app.environment=test",
                        "ism.app.database-schema=ism_app"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    AppProperties props = context.getBean(AppProperties.class);
                    assertThat(props.environment()).isEqualTo("test");
                    assertThat(props.databaseSchema()).isEqualTo("ism_app");
                });
    }

    // Check #17: Unexpected failure messages never leak secrets, SQL, or stack traces
    @Test
    void unexpectedFailureHidesSecretValuesAndStackTraces() throws Exception {
        MockMvc mvc = MockMvcBuilders
                .standaloneSetup(new FailingProbeController())
                .setControllerAdvice(new GlobalExceptionHandler())
                .addFilters(new CorrelationIdFilter())
                .build();

        MvcResult result = mvc.perform(get("/test-only/fail"))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.errorCode").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.correlationId").isNotEmpty())
                .andReturn();

        String body = result.getResponse().getContentAsString();
        assertThat(result.getResponse().getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(body).doesNotContain("SuperSecretSentinel123!");
        assertThat(body).doesNotContain("jdbc:postgresql://");
        assertThat(body).doesNotContain("SELECT secret_col");
        assertThat(body).doesNotContain("RuntimeException");
    }

    // Check #18: Test profile does not activate production configuration
    @Test
    void testProfileDoesNotActivateProductionProfile() {
        propertiesRunner
                .withPropertyValues(
                        "spring.profiles.active=test",
                        "ism.app.environment=test",
                        "ism.app.database-schema=ism_app"
                )
                .run(context -> {
                    assertThat(context).hasNotFailed();
                    String[] active = context.getEnvironment().getActiveProfiles();
                    assertThat(active).contains("test").doesNotContain("prod", "production");
                });
    }

    @Test
    void correlationIdFilterSanitizesUnsafeHeadersAndClearsMdc() throws Exception {
        CorrelationIdFilter filter = new CorrelationIdFilter();

        MockHttpServletRequest validReq = new MockHttpServletRequest("GET", "/actuator/health");
        validReq.addHeader(CorrelationIdFilter.HEADER_NAME, "req-12345678-valid");
        MockHttpServletResponse validRes = new MockHttpServletResponse();
        FilterChain noopChain = (req, res) -> {
            assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isEqualTo("req-12345678-valid");
        };
        filter.doFilter(validReq, validRes, noopChain);
        assertThat(validRes.getHeader(CorrelationIdFilter.HEADER_NAME)).isEqualTo("req-12345678-valid");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();

        MockHttpServletRequest badReq = new MockHttpServletRequest("GET", "/actuator/health");
        badReq.addHeader(CorrelationIdFilter.HEADER_NAME, "bad\r\ninjected<script>");
        MockHttpServletResponse badRes = new MockHttpServletResponse();
        filter.doFilter(badReq, badRes, (req, res) -> { });
        String generated = badRes.getHeader(CorrelationIdFilter.HEADER_NAME);
        assertThat(generated).isNotBlank().doesNotContain("\r", "\n", "<script>");
        assertThat(MDC.get(CorrelationIdFilter.MDC_KEY)).isNull();
    }

    @Configuration
    @EnableConfigurationProperties(AppProperties.class)
    static class PropsTestConfig {
    }

    @RestController
    static class FailingProbeController {
        @GetMapping("/test-only/fail")
        String fail() {
            throw new RuntimeException(
                    "Connection failed jdbc:postgresql://db/x password=SuperSecretSentinel123! SQL: SELECT secret_col");
        }
    }
}
