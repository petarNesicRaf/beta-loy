package com.beta.loyalty.service.customer;

import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.PointsAccount;
import com.beta.loyalty.domain.enums.CustomerStatus;
import com.beta.loyalty.dto.customer.ChangeCustomerPasswordRequest;
import com.beta.loyalty.dto.customer.CustomerMeResponse;
import com.beta.loyalty.dto.customer.CustomerStatsResponse;
import com.beta.loyalty.dto.customer.CustomerVenuePointsAccount;
import com.beta.loyalty.dto.customer.UpdateCustomerProfileRequest;
import com.beta.loyalty.domain.enums.RedemptionStatus;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.NotFoundException;
import com.beta.loyalty.exception.UnauthorizedException;
import com.beta.loyalty.repository.auth.CustomerIdentityRepository;
import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.repository.points.PointsAccountRepository;
import com.beta.loyalty.repository.redemption.RedemptionRequestRepository;
import com.beta.loyalty.security.CurrentUser;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class CustomerService {
    private final CustomerRepository customerRepository;
    private final PointsAccountRepository pointsAccountRepository;
    private final RedemptionRequestRepository redemptionRequestRepository;
    private final CustomerIdentityRepository customerIdentityRepository;
    private final PasswordEncoder passwordEncoder;
    private final com.beta.loyalty.service.auth.RefreshTokenService refreshTokenService;
    private final com.beta.loyalty.service.staff.StaffJoinService staffJoinService;
    private final com.beta.loyalty.repository.notification.DeviceTokenRepository deviceTokenRepository;

    @Transactional(readOnly = true)
    public CustomerMeResponse me() {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        Customer c = customerRepository.findById(customerId)
                .orElseThrow(() -> new NotFoundException("Customer not found"));
        return CustomerMeResponse.from(c);
    }

    @Transactional
    public CustomerMeResponse updateProfile(UUID customerId, UpdateCustomerProfileRequest req) {
        Customer c = customerRepository.findById(customerId)
                .orElseThrow(() -> new NotFoundException("Customer not found"));

        if (req.username() != null && !req.username().equals(c.getUsername())) {
            customerRepository.findByUsernameIgnoreCase(req.username())
                    .ifPresent(existing -> {
                        if (!existing.getId().equals(customerId)) {
                            throw new ConflictException("Username already taken");
                        }
                    });
            c.setUsername(req.username());
        }
        if (req.displayName() != null) c.setDisplayName(req.displayName());
        if (req.phone() != null) {
            // Phone is a login identifier (AuthService.findByPhone), so it must be unique - a
            // duplicate would make login by that number ambiguous. Blank clears it.
            String phone = req.phone().isBlank() ? null : req.phone().trim();
            if (phone != null && customerRepository.existsByPhoneAndIdNot(phone, customerId)) {
                throw new ConflictException("Phone number already in use");
            }
            c.setPhone(phone);
        }

        try {
            return CustomerMeResponse.from(customerRepository.saveAndFlush(c));
        } catch (DataIntegrityViolationException e) {
            // Lost race on the username/phone unique constraint - report it as a conflict, not a 500.
            throw new ConflictException("Username or phone already taken");
        }
    }

    @Transactional
    public void changePassword(UUID customerId, ChangeCustomerPasswordRequest req) {
        Customer c = customerRepository.findById(customerId)
                .orElseThrow(() -> new NotFoundException("Customer not found"));
        if (c.getPasswordHash() == null) {
            throw new ConflictException("Account uses social login — password change not supported");
        }
        if (!passwordEncoder.matches(req.currentPassword(), c.getPasswordHash())) {
            // 400, not 401: the apps read a 401 as "session expired" and log the user out.
            throw new IllegalArgumentException("Current password is incorrect");
        }
        c.setPasswordHash(passwordEncoder.encode(req.newPassword()));
        customerRepository.save(c);
    }

    @Transactional
    public void deleteAccount(UUID customerId) {
        Customer c = customerRepository.findById(customerId)
                .orElseThrow(() -> new NotFoundException("Customer not found"));

        // GDPR / store "delete my account": the row is kept so points and receipt history stay
        // referentially intact, but every piece of personal data is stripped and the unique
        // identifiers (email / username / phone) are freed for reuse. Social links are removed so
        // signing in again with the same Google/Apple account creates a brand-new customer rather
        // than resurrecting this disabled one.
        customerIdentityRepository.deleteByCustomer_Id(customerId);
        refreshTokenService.revokeAll(customerId); // end every session of the deleted account
        // Staff profiles this person got through join requests end with the account: disabled,
        // their sessions revoked, any copied name cleared, pending join requests cancelled.
        staffJoinService.endAllForPerson(customerId);
        deviceTokenRepository.deleteAllByCustomerId(customerId); // no more pushes to their phones
        c.setStatus(CustomerStatus.DISABLED);
        c.setEmail(null);
        c.setPhone(null);
        c.setDisplayName(null);
        c.setPasswordHash(null);
        c.setUsername("deleted_" + customerId.toString().replace("-", "").substring(0, 16));
        customerRepository.save(c);
    }

    @Transactional(readOnly = true)
    public CustomerStatsResponse getStats() {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        long totalPoints = pointsAccountRepository.sumBalanceByCustomerId(customerId);
        long venuesCount = pointsAccountRepository.countByCustomerId(customerId);
        long rewardsRedeemed = redemptionRequestRepository
                .countByCustomerIdAndStatus(customerId, RedemptionStatus.FULFILLED);
        return new CustomerStatsResponse(totalPoints, venuesCount, rewardsRedeemed);
    }

    @Transactional(readOnly = true)
    public List<CustomerVenuePointsAccount> pointsAccPerVenue() {
        UUID customerId = CurrentUser.requirePrincipal().userId();
        List<PointsAccount> accounts = pointsAccountRepository
                .findByCustomer_IdAndCurrentBalanceGreaterThan(customerId, 0L);
        return accounts.stream()
                .map(pa -> new CustomerVenuePointsAccount(
                        pa.getVenue().getId(),
                        pa.getVenue().getName(),
                        pa.getCurrentBalance()
                )).toList();
    }
}
