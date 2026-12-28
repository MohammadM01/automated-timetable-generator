import { getVersioned, putVersioned } from "../../lib/api/client";
import type { CalendarResponse, ReplaceCalendarRequest, VersionedResponse } from "../../types/api";

export const calendarApi = {
  getCalendar(yearId: string, signal?: AbortSignal): Promise<VersionedResponse<CalendarResponse>> {
    return getVersioned<CalendarResponse>(`/api/v1/academic-years/${yearId}/calendar`, signal);
  },

  replaceCalendar(
    yearId: string,
    body: ReplaceCalendarRequest,
    etag: string | null
  ): Promise<VersionedResponse<CalendarResponse>> {
    return putVersioned<CalendarResponse>(`/api/v1/academic-years/${yearId}/calendar`, body, etag);
  },
};
