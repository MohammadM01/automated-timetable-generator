package io.github.mohammadm01.ismtimetables;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Automated architectural guardrails for the iSM Timetables Modular Monolith.
 * <p>
 * Rules targeting currently populated packages ({@code config}, root) run strictly non-empty.
 * Rules targeting future business modules ({@code scheduler}, {@code audit}) use
 * {@code allowEmptyShould(true)} solely because those modules contain only {@code package-info.java}
 * during Phase 8 foundation scaffolding; they will enforce automatically once classes are added.
 */
@AnalyzeClasses(
        packages = "io.github.mohammadm01.ismtimetables",
        importOptions = ImportOption.DoNotIncludeTests.class
)
class ArchitectureRulesTest {

    @ArchTest
    static final ArchRule configDoesNotDependOnFutureBusinessModules = noClasses()
            .that().resideInAPackage("..config..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..identity..",
                    "..schoolconfig..",
                    "..generation..",
                    "..scheduler..",
                    "..timetable..",
                    "..reporting.."
            );

    @ArchTest
    static final ArchRule noJavaUtilLoggingInProductionCode = noClasses()
            .should().dependOnClassesThat().resideInAPackage("java.util.logging..");

    @ArchTest
    static final ArchRule controllerAdviceNamedHandler = classes()
            .that().areAnnotatedWith(RestControllerAdvice.class)
            .should().haveSimpleNameEndingWith("Handler");

    // Forward guardrail — currently empty (package-info.java only in Phase 8)
    @ArchTest
    static final ArchRule schedulerRemainsFrameworkAndModuleFree = noClasses()
            .that().resideInAPackage("..scheduler..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "org.springframework..",
                    "jakarta.persistence..",
                    "jakarta.servlet..",
                    "..identity..",
                    "..schoolconfig..",
                    "..generation..",
                    "..timetable..",
                    "..reporting..",
                    "..audit.."
            )
            .allowEmptyShould(true);

    // Forward guardrail — currently empty (package-info.java only in Phase 8)
    @ArchTest
    static final ArchRule auditDoesNotDependOnBusinessModules = noClasses()
            .that().resideInAPackage("..audit..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..identity..",
                    "..schoolconfig..",
                    "..generation..",
                    "..scheduler..",
                    "..timetable..",
                    "..reporting.."
            )
            .allowEmptyShould(true);
}
