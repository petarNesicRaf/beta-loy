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

    // Serializes everything the staff join flow does for one person (sending requests, approving
    // them), so two concurrent approvals can't give one person two profiles/venues.
    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Customer c where c.id = :id")
    Optional<Customer> findByIdForUpdate(@Param("id") UUID id);

    // Phone doubles as a login identifier, so it must stay unique across customers.
    boolean existsByPhoneAndIdNot(String phone, UUID id);

    @Query("""
      select c from Customer c
      where lower(c.username) like lower(concat(:q, '%')) escape '\\'
        and c.status = 'ACTIVE'
    """)
    Page<Customer> searchByUsernamePrefix(@Param("q") String q, Pageable pageable);

    // Staff customer lookup, scoped to one venue: only ACTIVE customers who actually have a points
    // account at that venue, matched by username/display-name prefix (:q already lowercased and
    // LIKE-escaped by the caller). Keeps a cashier from enumerating the whole platform.
    @Query("""
      select c from Customer c
      where c.status = 'ACTIVE'
        and (lower(c.username) like concat(:q, '%') escape '\\'
             or lower(c.displayName) like concat(:q, '%') escape '\\')
        and exists (select 1 from PointsAccount pa where pa.customer = c and pa.venue.id = :venueId)
    """)
    Page<Customer> searchAtVenueByUsernameOrName(@Param("venueId") UUID venueId,
                                                 @Param("q") String q,
                                                 Pageable pageable);
}
