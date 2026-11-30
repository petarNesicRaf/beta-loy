package com.beta.loyalty.seed;

import com.beta.loyalty.domain.enums.StaffStatus;
import com.beta.loyalty.domain.Role;
import com.beta.loyalty.domain.StaffUser;
import com.beta.loyalty.domain.VenueStaffAssignment;
import com.beta.loyalty.domain.Tenant;
import com.beta.loyalty.domain.Venue;
import com.beta.loyalty.repository.staff.RoleRepository;
import com.beta.loyalty.repository.staff.StaffUserRepository;
import com.beta.loyalty.repository.tenant.TenantRepository;
import com.beta.loyalty.repository.venue.VenueRepository;
import com.beta.loyalty.repository.venue.VenueStaffAssignmentRepository;
import jakarta.transaction.Transactional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.Set;

/**
 * Seeds staff users, roles, and venue assignments.
 * Runs after TenantVenueSeeder (Order 1).
 *
 * Only two roles exist: OWNER and STAFF (see VenueStaffService.ASSIGNABLE_ROLES) - there is
 * no MANAGER/CASHIER distinction, so seed data mirrors that: one OWNER and one STAFF account
 * per tenant, each assigned to every venue in that tenant.
 *
 * Staff credentials (all share the same password for dev convenience):
 *   docker.owner@example.com / Staff123!  — OWNER, Docker Dorcol + Docker NBG
 *   docker.staff@example.com / Staff123!  — STAFF, Docker Dorcol + Docker NBG
 *   saint.owner@example.com  / Staff123!  — OWNER, Saint Stadion + Saint Bulevar
 *   saint.staff@example.com  / Staff123!  — STAFF, Saint Stadion + Saint Bulevar
 */
@Component
@Order(2)
@RequiredArgsConstructor
public class StaffSeeder implements ApplicationRunner {

    private final TenantRepository tenantRepository;
    private final VenueRepository venueRepository;
    private final StaffUserRepository staffUserRepository;
    private final RoleRepository roleRepository;
    private final VenueStaffAssignmentRepository assignmentRepository;
    private final PasswordEncoder passwordEncoder;

    @Value("${app.seed.enabled:false}")
    private boolean enabled;

    private static final String STAFF_PASSWORD = "Staff123!";

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) return;

        Tenant docker = tenantRepository.findByNameIgnoreCase("Docker Corp").orElse(null);
        Tenant saint  = tenantRepository.findByNameIgnoreCase("Saint Tenant").orElse(null);
        if (docker == null || saint == null) return;

        seedTenantStaff(docker, "docker.owner@example.com", "Docker Owner",
                "docker.staff@example.com", "Docker Staff",
                "Docker Dorcol", "Docker NBG");
        seedTenantStaff(saint, "saint.owner@example.com", "Saint Owner",
                "saint.staff@example.com", "Saint Staff",
                "Saint Stadion", "Saint Bulevar");
    }

    private void seedTenantStaff(Tenant tenant,
                                  String ownerEmail, String ownerName,
                                  String staffEmail, String staffName,
                                  String... venueNames) {
        Role ownerRole = seedRole(tenant, "OWNER");
        Role staffRole = seedRole(tenant, "STAFF");

        StaffUser owner = seedStaff(tenant, ownerEmail, ownerName, Set.of(ownerRole));
        StaffUser staff = seedStaff(tenant, staffEmail, staffName, Set.of(staffRole));

        for (String venueName : venueNames) {
            venueRepository.findByTenantAndNameIgnoreCase(tenant, venueName).ifPresent(v -> {
                assign(owner, v);
                assign(staff, v);
            });
        }
    }

    private Role seedRole(Tenant tenant, String name) {
        return roleRepository.findByTenantAndName(tenant, name).orElseGet(() -> {
            Role r = new Role();
            r.setTenant(tenant);
            r.setName(name);
            return roleRepository.save(r);
        });
    }

    private StaffUser seedStaff(Tenant tenant, String email, String displayName, Set<Role> roles) {
        return staffUserRepository.findByEmail(email).orElseGet(() -> {
            StaffUser s = new StaffUser();
            s.setTenant(tenant);
            s.setEmail(email);
            s.setPasswordHash(passwordEncoder.encode(STAFF_PASSWORD));
            s.setStatus(StaffStatus.ACTIVE);
            s.getRoles().addAll(roles);
            StaffUser saved = staffUserRepository.save(s);
            System.out.println("[SEED] Staff created: " + email + " (" + tenant.getName() + ")");
            return saved;
        });
    }

    private void assign(StaffUser staff, Venue venue) {
        if (assignmentRepository.existsByStaffUserIdAndVenueIdAndActiveTrue(staff.getId(), venue.getId())) return;
        VenueStaffAssignment a = new VenueStaffAssignment();
        a.setStaffUser(staff);
        a.setVenue(venue);
        a.setActive(true);
        assignmentRepository.save(a);
        System.out.println("[SEED] Assigned " + staff.getEmail() + " → " + venue.getName());
    }
}
