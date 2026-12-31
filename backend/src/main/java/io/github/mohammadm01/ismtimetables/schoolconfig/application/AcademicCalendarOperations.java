package io.github.mohammadm01.ismtimetables.schoolconfig.application;

import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.AcademicTermResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.AcademicYearResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CalendarResponse;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CreateAcademicTermRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.CreateAcademicYearRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.ReplaceCalendarRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateAcademicTermRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.UpdateAcademicYearRequest;
import io.github.mohammadm01.ismtimetables.schoolconfig.api.SchoolConfigDtos.VersionedResult;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import java.util.List;
import java.util.UUID;

/**
 * Public application boundary for academic years, terms, and dynamic weekly calendars.
 */
public interface AcademicCalendarOperations {

    List<AcademicYearResponse> listAcademicYears(AuthorizedSchool school);

    VersionedResult<AcademicYearResponse> getAcademicYear(AuthorizedSchool school, UUID yearId);

    VersionedResult<AcademicYearResponse> createAcademicYear(
            AuthorizedSchool school,
            CreateAcademicYearRequest request
    );

    VersionedResult<AcademicYearResponse> updateAcademicYear(
            AuthorizedSchool school,
            UUID yearId,
            String ifMatch,
            UpdateAcademicYearRequest request
    );

    AcademicTermResponse createAcademicTerm(
            AuthorizedSchool school,
            UUID yearId,
            CreateAcademicTermRequest request
    );

    AcademicTermResponse updateAcademicTerm(
            AuthorizedSchool school,
            UUID yearId,
            UUID termId,
            UpdateAcademicTermRequest request
    );

    void deleteAcademicTerm(
            AuthorizedSchool school,
            UUID yearId,
            UUID termId
    );

    VersionedResult<CalendarResponse> getCalendar(AuthorizedSchool school, UUID yearId);

    VersionedResult<CalendarResponse> replaceCalendar(
            AuthorizedSchool school,
            UUID yearId,
            String ifMatch,
            ReplaceCalendarRequest request
    );
}
