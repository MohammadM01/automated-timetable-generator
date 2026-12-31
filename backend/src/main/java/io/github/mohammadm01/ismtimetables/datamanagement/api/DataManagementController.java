package io.github.mohammadm01.ismtimetables.datamanagement.api;

import io.github.mohammadm01.ismtimetables.datamanagement.api.DataManagementDtos.*;
import io.github.mohammadm01.ismtimetables.datamanagement.application.DataManagementService;
import io.github.mohammadm01.ismtimetables.shared.security.AuthorizedSchool;
import io.github.mohammadm01.ismtimetables.shared.security.TenantPrincipalPort;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authorized school owner endpoints for school summary counts, controlled resets,
 * permanent single-owner account deletion, and minimal reset audit history.
 */
@RestController
@RequestMapping("/api/v1/data-management")
public class DataManagementController {

    private final TenantPrincipalPort tenantPrincipalPort;
    private final DataManagementService dataManagementService;
    private final boolean cookieSecure;

    public DataManagementController(
            TenantPrincipalPort tenantPrincipalPort,
            DataManagementService dataManagementService,
            @Value("${ism.security.cookie-secure:false}") boolean cookieSecure
    ) {
        this.tenantPrincipalPort = tenantPrincipalPort;
        this.dataManagementService = dataManagementService;
        this.cookieSecure = cookieSecure;
    }

    @GetMapping("/summary")
    public SchoolDataSummaryResponse getSummary() {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return dataManagementService.getSummary(school);
    }

    @GetMapping("/audit-history")
    public List<DataAuditEventResponse> getAuditHistory() {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return dataManagementService.listAuditHistory(school);
    }

    @PostMapping("/reset/preview")
    public ResetPreviewResponse previewReset(@Valid @RequestBody ResetPreviewRequest request) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return dataManagementService.previewReset(school, request);
    }

    @PostMapping("/reset/confirm")
    public ResetConfirmResponse confirmReset(
            @Valid @RequestBody ResetConfirmRequest request,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return dataManagementService.confirmReset(school, request, idempotencyKey);
    }

    @PostMapping("/account-deletion/preview")
    public AccountDeletionPreviewResponse previewAccountDeletion() {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        return dataManagementService.previewAccountDeletion(school);
    }

    @PostMapping("/account-deletion/confirm")
    public AccountDeletionConfirmResponse confirmAccountDeletion(
            @Valid @RequestBody AccountDeletionConfirmRequest request,
            HttpServletRequest httpRequest,
            HttpServletResponse httpResponse
    ) {
        AuthorizedSchool school = tenantPrincipalPort.requireActivePrincipal();
        AccountDeletionConfirmResponse response = dataManagementService.confirmAccountDeletion(school, request);

        // Immediately clear in-memory security context, HTTP session, and JSESSIONID cookie
        SecurityContextHolder.clearContext();
        HttpSession session = httpRequest.getSession(false);
        if (session != null) {
            try {
                session.invalidate();
            } catch (IllegalStateException ignored) {
                // Already invalidated by DB session deletion inside the purge function
            }
        }
        Cookie clearCookie = new Cookie("JSESSIONID", "");
        clearCookie.setPath("/");
        clearCookie.setMaxAge(0);
        clearCookie.setHttpOnly(true);
        clearCookie.setSecure(cookieSecure);
        httpResponse.addCookie(clearCookie);

        return response;
    }
}
