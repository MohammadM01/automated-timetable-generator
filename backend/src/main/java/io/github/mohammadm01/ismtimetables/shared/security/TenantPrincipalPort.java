package io.github.mohammadm01.ismtimetables.shared.security;

/**
 * Public cross-module authorization seam allowing business modules to obtain the
 * verified active {@code PRINCIPAL} tenant context without importing {@code identity}.
 */
public interface TenantPrincipalPort {

    AuthorizedSchool requireActivePrincipal();
}
