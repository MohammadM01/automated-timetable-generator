package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkCreateDivisionsRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkCreateDivisionsResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.BulkDivisionsPreviewResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassCapacityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassSectionResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ClassUnavailabilityResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateClassSectionRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.CreateStandardRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.ReplaceClassUnavailabilityRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardListResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.StandardResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.UpdateClassSectionRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.AcademicStructureDtos.UpdateStandardRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.UUID;

/**
 * Public application facades for Phase 12 Academic Structure inside {@code schoolconfig}.
 */
public interface AcademicStructureOperations {

    interface Standards {
        StandardListResponse listStandards(AuthorizedSchool auth, UUID yearId, Boolean active);

        VersionedResult<StandardResponse> getStandard(AuthorizedSchool auth, UUID yearId, UUID standardId);

        VersionedResult<StandardResponse> createStandard(
                AuthorizedSchool auth,
                UUID yearId,
                CreateStandardRequest request
        );

        VersionedResult<StandardResponse> updateStandard(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                String ifMatch,
                UpdateStandardRequest request
        );
    }

    interface ClassSections {
        ClassSectionListResponse listClassSections(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                Boolean active
        );

        VersionedResult<ClassSectionResponse> getClassSection(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId
        );

        VersionedResult<ClassSectionResponse> createClassSection(
                AuthorizedSchool auth,
                UUID yearId,
                CreateClassSectionRequest request
        );

        VersionedResult<ClassSectionResponse> updateClassSection(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                String ifMatch,
                UpdateClassSectionRequest request
        );

        BulkDivisionsPreviewResponse previewBulkDivisions(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                BulkCreateDivisionsRequest request
        );

        BulkCreateDivisionsResponse bulkCreateDivisions(
                AuthorizedSchool auth,
                UUID yearId,
                UUID standardId,
                BulkCreateDivisionsRequest request
        );
    }

    interface ClassAvailability {
        VersionedResult<ClassUnavailabilityResponse> getUnavailability(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId
        );

        VersionedResult<ClassUnavailabilityResponse> replaceUnavailability(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId,
                String ifMatch,
                ReplaceClassUnavailabilityRequest request
        );

        ClassCapacityResponse getCapacity(
                AuthorizedSchool auth,
                UUID yearId,
                UUID classSectionId
        );
    }
}
