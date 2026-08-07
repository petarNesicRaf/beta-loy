package com.beta.loyalty.security;

import com.beta.loyalty.security.jwt.JwtService;
import com.beta.loyalty.service.receipt.StaffReceiptService;
import com.beta.loyalty.service.venue.StaffVenueService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.List;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies the role gate end-to-end through the real Spring Security filter chain and
 * @PreAuthorize/RoleHierarchy AOP - not just by calling service methods directly, since
 * hasRole('STAFF')/hasRole('OWNER') enforcement only actually runs behind that proxy.
 *
 * Underlying services are mocked so the assertions are purely about the role gate
 * (401/403/200), independent of business data.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class RoleAndTenantAuthorizationTest {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private JwtService jwtService;

    // VenueController (owner-only, /api/venue/venues)
    @MockitoBean
    private StaffVenueService staffVenueService;

    // StaffReceiptController (staff-shared, /api/staff/receipts)
    @MockitoBean
    private StaffReceiptService staffReceiptService;

    private final UUID tenantId = UUID.randomUUID();

    @Test
    void staffCannotHitOwnerOnlyEndpoint() throws Exception {
        String staffToken = mintToken(UserType.STAFF, tenantId, "ROLE_STAFF");

        mockMvc.perform(get("/api/venue/venues")
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void ownerCanHitOwnerOnlyEndpoint() throws Exception {
        when(staffVenueService.listVenues(any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        String ownerToken = mintToken(UserType.STAFF, tenantId, "ROLE_OWNER");

        mockMvc.perform(get("/api/venue/venues")
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());
    }

    @Test
    void staffCanHitStaffSharedEndpoint() throws Exception {
        UUID venueId = UUID.randomUUID();
        when(staffReceiptService.listReceipts(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        String staffToken = mintToken(UserType.STAFF, tenantId, "ROLE_STAFF");

        mockMvc.perform(get("/api/staff/receipts")
                        .param("venueId", venueId.toString())
                        .header("Authorization", "Bearer " + staffToken))
                .andExpect(status().isOk());
    }

    @Test
    void ownerCanHitStaffSharedEndpoint_viaRoleHierarchy() throws Exception {
        UUID venueId = UUID.randomUUID();
        when(staffReceiptService.listReceipts(any(), any(), any(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of()));

        // OWNER holds only ROLE_OWNER on the token - reaching a hasRole('STAFF') endpoint
        // proves the RoleHierarchy (ROLE_OWNER > ROLE_STAFF) bean is actually wired in,
        // not just that the endpoint happens to allow multiple roles.
        String ownerToken = mintToken(UserType.STAFF, tenantId, "ROLE_OWNER");

        mockMvc.perform(get("/api/staff/receipts")
                        .param("venueId", venueId.toString())
                        .header("Authorization", "Bearer " + ownerToken))
                .andExpect(status().isOk());
    }

    @Test
    void unauthenticatedRequestIsRejected() throws Exception {
        // No custom AuthenticationEntryPoint is configured, so Spring Security's default for
        // an anonymous (not "authenticated") principal hitting an authenticated() matcher is
        // 403, not 401 - 401 is reserved for a present-but-invalid token (see JwtAuthFilter's
        // catch block, which sends 401 directly).
        mockMvc.perform(get("/api/venue/venues"))
                .andExpect(status().isForbidden());
    }

    @Test
    void invalidTokenIsRejectedWithUnauthorized() throws Exception {
        mockMvc.perform(get("/api/venue/venues")
                        .header("Authorization", "Bearer not-a-real-token"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void customerTokenCannotHitStaffOrOwnerEndpoints() throws Exception {
        String customerToken = mintToken(UserType.CUSTOMER, null, "ROLE_CUSTOMER");

        mockMvc.perform(get("/api/venue/venues")
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());

        mockMvc.perform(get("/api/staff/receipts")
                        .param("venueId", UUID.randomUUID().toString())
                        .header("Authorization", "Bearer " + customerToken))
                .andExpect(status().isForbidden());
    }

    private String mintToken(UserType type, UUID tenantId, String role) {
        AuthPrincipal principal = new AuthPrincipal(UUID.randomUUID(), type, tenantId, null);
        return jwtService.mintAccessToken(principal, List.of(role));
    }
}
