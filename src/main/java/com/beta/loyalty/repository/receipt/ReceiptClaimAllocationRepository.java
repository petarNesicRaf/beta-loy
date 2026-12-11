package com.beta.loyalty.repository.receipt;

import com.beta.loyalty.domain.ReceiptClaimAllocation;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;
import java.util.UUID;

public interface ReceiptClaimAllocationRepository extends JpaRepository<ReceiptClaimAllocation, UUID> {

    Optional<ReceiptClaimAllocation> findByIdAndRecipientCustomer_Id(UUID id, UUID recipientCustomerId);

    // Split shares waiting on this customer's accept/decline, newest first. Fetch-joins the
    // claim/receipt/venue (all to-one associations, so this is pagination-safe) so the response
    // can be built without N+1 lazy loads.
    @Query("""
        select a from ReceiptClaimAllocation a
        join fetch a.receiptClaim c
        join fetch c.receipt r
        join fetch c.venue v
        where a.recipientCustomer.id = :recipientId
          and a.status = com.beta.loyalty.domain.enums.AllocationStatus.PENDING
        order by a.createdAt desc
    """)
    Page<ReceiptClaimAllocation> findPendingForRecipient(@Param("recipientId") UUID recipientId, Pageable pageable);

    @org.springframework.data.jpa.repository.Query("select a.receiptClaim.id from ReceiptClaimAllocation a where a.id = :id")
    java.util.Optional<java.util.UUID> findClaimIdById(@org.springframework.data.repository.query.Param("id") java.util.UUID id);
}
