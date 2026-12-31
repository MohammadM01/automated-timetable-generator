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
 * All Phase 15.0 {@code scheduler} and {@code generation} rules execute strictly non-empty.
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

    @ArchTest
    static final ArchRule controllersMustNotDependOnPersistence = noClasses()
            .that().resideInAPackage("..api..")
            .should().dependOnClassesThat().resideInAPackage("..persistence..");

    @ArchTest
    static final ArchRule identityDoesNotAccessOtherModulePersistence = noClasses()
            .that().resideInAPackage("..identity..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..schoolconfig.persistence..",
                    "..audit.persistence.."
            );

    @ArchTest
    static final ArchRule schoolConfigDoesNotDependOnIdentity = noClasses()
            .that().resideInAPackage("..schoolconfig..")
            .should().dependOnClassesThat().resideInAPackage("..identity..");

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
            );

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
            );

    @ArchTest
    static final ArchRule schedulerDomainAndApplicationDoNotImportOrTools = noClasses()
            .that().resideInAnyPackage("..scheduler.domain..", "..scheduler.application..")
            .should().dependOnClassesThat().resideInAPackage("com.google.ortools..");

    @ArchTest
    static final ArchRule generationAdapterDoesNotBypassSchoolConfigPersistenceOrNativeSolver = noClasses()
            .that().resideInAPackage("..generation..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..schoolconfig.persistence..",
                    "..scheduler.infrastructure.ortools.."
            );

    @ArchTest
    static final ArchRule schoolImportUsesPublicFacadesNotSchoolConfigPersistence = noClasses()
            .that().resideInAPackage("..schoolimport..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..schoolconfig.persistence..",
                    "..identity.persistence..",
                    "..scheduler.infrastructure.ortools.."
            );

    @ArchTest
    static final ArchRule substitutionUsesPublicPortsNotOtherModulePersistence = noClasses()
            .that().resideInAPackage("..substitution..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..schoolconfig.persistence..",
                    "..identity.persistence..",
                    "..timetable.infrastructure..",
                    "..generation.infrastructure.."
            );

    @ArchTest
    static final ArchRule roomsUsesPublicPortsNotOtherModulePersistence = noClasses()
            .that().resideInAPackage("..rooms..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..schoolconfig.persistence..",
                    "..identity.persistence..",
                    "..timetable.infrastructure..",
                    "..generation.infrastructure..",
                    "..scheduler.infrastructure.ortools.."
            );

    @ArchTest
    static final ArchRule dataManagementUsesPublicPortsNotOtherModulePersistence = noClasses()
            .that().resideInAPackage("..datamanagement..")
            .should().dependOnClassesThat().resideInAnyPackage(
                    "..schoolconfig.persistence..",
                    "..identity.persistence..",
                    "..timetable.infrastructure..",
                    "..generation.infrastructure..",
                    "..scheduler.infrastructure.ortools.."
            );
}
