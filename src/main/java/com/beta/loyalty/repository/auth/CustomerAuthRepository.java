package com.beta.loyalty.repository.auth;

import com.beta.loyalty.domain.Customer;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CustomerAuthRepository extends JpaRepository<Customer, UUID> {
    Optional<Customer> findByEmailIgnoreCase(String email);

    java.util.List<Customer> findAllByEmailIgnoreCase(String email);
    Optional<Customer> findByPhone(String phone);
    boolean existsByEmailIgnoreCase(String email);
    boolean existsByUsernameIgnoreCase(String username);
}
