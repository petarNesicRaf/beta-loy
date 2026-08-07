package com.beta.loyalty.security;

import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.domain.VenueStaffAssignment;
import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.domain.enums.TenantStatus;
import com.beta.loyalty.domain.enums.VenueStatus;
import com.beta.loyalty.domain.enums.VenueType;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end through the real Spring context + Security filter chain + a real DB, exercising
 * the actual /register, /login and /me endpoints rather than calling AuthService directly
 * (see AuthServiceLoginTest for the finer-grained, mocked variant of the same scenarios).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.MOCK)
@AutoConfigureMockMvc
class AuthEndpointsIntegrationTest {

    @Autowired private MockMvc mockMvc;
    // Not @Autowired: this app's context doesn't expose a plain ObjectMapper bean to wire into
    // (Spring Boot 4's Jackson autoconfiguration provides other shapes) - a throwaway instance
    // is all this test needs for reading response bodies.
    private final ObjectMapper objectMapper = new ObjectMapper();
    @Autowired private CustomerRepository customerRepository;
    @Autowired private TenantRepository tenantRepository;
    @Autowired private VenueRepository venueRepository;
    @Autowired private StaffUserRepository staffUserRepository;
    @Autowired private RoleRepository roleRepository;
    @Autowired private VenueStaffAssignmentRepository assignmentRepository;
    @Autowired private PasswordEncoder passwordEncoder;

    private final String runId = UUID.randomUUID().toString().substring(0, 8);
    private UUID createdCustomerId;
    private UUID createdTenantId;

    @AfterEach
    @Transactional
    void cleanup() {
        if (createdCustomerId != null) {
            customerRepository.deleteById(createdCustomerId);
        }
        if (createdTenantId != null) {
            // cascade manually: assignments -> staff -> venues -> roles -> tenant
            staffUserRepository.findAllByTenantId(createdTenantId, org.springframework.data.domain.Pageable.unpaged())
                    .forEach(s -> assignmentRepository.findAllByStaffUserIdAndActiveTrue(s.getId())
                            .forEach(a -> assignmentRepository.deleteById(a.getId())));
            staffUserRepository.findAllByTenantId(createdTenantId, org.springframework.data.domain.Pageable.unpaged())
                    .forEach(s -> staffUserRepository.deleteById(s.getId()));
            venueRepository.findAllByTenantId(createdTenantId, org.springframework.data.domain.Pageable.unpaged())
                    .forEach(v -> venueRepository.deleteById(v.getId()));
            roleRepository.findAllByTenantIdAndNameIn(createdTenantId, Set.of("OWNER", "STAFF"))
                    .forEach(r -> roleRepository.deleteById(r.getId()));
            tenantRepository.deleteById(createdTenantId);
        }
    }

    @Test
    void customerCanRegisterThenLogIn() throws Exception {
        String email = "reg-" + runId + "@example.com";
        String body = """
                {"email":"%s","username":"user%s","password":"Password123!"}
                """.formatted(email, runId);

        String response = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.userType").value("CUSTOMER"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_CUSTOMER"))
                .andReturn().getResponse().getContentAsString();

        JsonNode json = objectMapper.readTree(response);
        createdCustomerId = UUID.fromString(json.get("userId").asText());

        // Same credentials, unified /login (not the legacy /customer/login) - real password check.
        mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"identifier":"%s","password":"Password123!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userType").value("CUSTOMER"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_CUSTOMER"));
    }

    @Test
    void registerRejectsDuplicateEmail() throws Exception {
        String email = "dup-" + runId + "@example.com";
        String body = """
                {"email":"%s","username":"dupuser%s","password":"Password123!"}
                """.formatted(email, runId);

        String response = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        createdCustomerId = UUID.fromString(objectMapper.readTree(response).get("userId").asText());

        mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","username":"someoneelse%s","password":"Password123!"}
                                """.formatted(email, runId)))
                .andExpect(status().isConflict());
    }

    @Test
    void meRequiresAuthentication() throws Exception {
        mockMvc.perform(get("/api/v1/auth/me"))
                .andExpect(status().isForbidden()); // anonymous, not authenticated() - see RoleAndTenantAuthorizationTest
    }

    @Test
    void meReturnsCustomerShellInfo() throws Exception {
        String email = "me-" + runId + "@example.com";
        String registerResp = mockMvc.perform(post("/api/v1/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"%s","username":"meuser%s","password":"Password123!"}
                                """.formatted(email, runId)))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();

        JsonNode json = objectMapper.readTree(registerResp);
        createdCustomerId = UUID.fromString(json.get("userId").asText());
        String token = json.get("accessToken").asText();

        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("CUSTOMER"))
                .andExpect(jsonPath("$.email").value(email))
                .andExpect(jsonPath("$.tenantId").doesNotExist())
                .andExpect(jsonPath("$.venueId").doesNotExist());
    }

    @Test
    void provisionedStaffLogsInViaUnifiedEndpoint_receivesRoleStaffAndCorrectVenue() throws Exception {
        Tenant tenant = new Tenant();
        tenant.setName("Auth Test Tenant " + runId);
        tenant.setStatus(TenantStatus.ACTIVE);
        tenant = tenantRepository.save(tenant);
        createdTenantId = tenant.getId();

        Venue venue = new Venue();
        venue.setTenant(tenant);
        venue.setName("Auth Test Venue " + runId);
        venue.setCountry("RS");
        venue.setStatus(VenueStatus.ACTIVE);
        venue.setType(VenueType.DEFAULT);
        venue = venueRepository.save(venue);

        Role staffRole = new Role();
        staffRole.setTenant(tenant);
        staffRole.setName("STAFF");
        staffRole = roleRepository.save(staffRole);

        String email = "staff-" + runId + "@example.com";
        StaffUser staff = new StaffUser();
        staff.setTenant(tenant);
        staff.setEmail(email);
        staff.setPasswordHash(passwordEncoder.encode("StaffPass123!"));
        staff.setStatus(StaffStatus.ACTIVE);
        staff.setRoles(new HashSet<>(Set.of(staffRole)));
        staff = staffUserRepository.save(staff);

        VenueStaffAssignment assignment = new VenueStaffAssignment();
        assignment.setVenue(venue);
        assignment.setStaffUser(staff);
        assignment.setActive(true);
        assignmentRepository.save(assignment);

        // Logs in through the SAME endpoint customers use - never declares a role.
        String response = mockMvc.perform(post("/api/v1/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"identifier":"%s","password":"StaffPass123!"}
                                """.formatted(email)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.userType").value("STAFF"))
                .andExpect(jsonPath("$.roles[0]").value("ROLE_STAFF"))
                .andExpect(jsonPath("$.tenantId").value(tenant.getId().toString()))
                .andExpect(jsonPath("$.venueId").value(venue.getId().toString()))
                .andReturn().getResponse().getContentAsString();

        // Same token, /me shows the right shell info for the client.
        String token = objectMapper.readTree(response).get("accessToken").asText();
        mockMvc.perform(get("/api/v1/auth/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.role").value("STAFF"))
                .andExpect(jsonPath("$.venueId").value(venue.getId().toString()));

        // Role gate still independently enforced: a STAFF token from a REAL login (not hand-minted)
        // cannot reach an owner-only endpoint.
        mockMvc.perform(get("/api/venue/venues").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }
}
