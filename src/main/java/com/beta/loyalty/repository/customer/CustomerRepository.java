package com.beta.loyalty.repository.customer;

import com.beta.loyalty.domain.Customer;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;
@Repository
public interface CustomerRepository extends JpaRepository<Customer, UUID> {
    Optional<Customer> findByUsernameIgnoreCase(String username);

    // Phone doubles as a login identifier, so it must stay unique across customers.
    boolean existsByPhoneAndIdNot(String phone, UUID id);

    @Query("""
      select c from Customer c
      where lower(c.username) like lower(concat(:q, '%')) escape '\\'
        and c.status = 'ACTIVE'
    """)
    Page<Customer> searchByUsernamePrefix(@Param("q") String q, Pageable pageable);

    @Query("""
      select c from Customer c
      where lower(c.email) like lower(concat('%', :q, '%'))
         or lower(c.username) like lower(concat('%', :q, '%'))
    """)
    Page<Customer> searchByEmailOrUsername(@Param("q") String q, Pageable pageable);
}
