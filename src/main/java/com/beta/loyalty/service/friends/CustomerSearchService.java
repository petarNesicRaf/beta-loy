package com.beta.loyalty.service.friends;

import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.CustomerFriendship;
import com.beta.loyalty.domain.enums.FriendshipStatus;
import com.beta.loyalty.dto.friends.CustomerSearchItemDto;
import com.beta.loyalty.repository.friends.CustomerFriendshipRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
public class CustomerSearchService {

    private final CustomerRepository customerRepository;
    private final CustomerFriendshipRepository friendshipRepository;

    // Cap how many usernames one search can return, so the page-size query param can't be used to
    // dump the whole user base in one call.
    private static final int MAX_PAGE_SIZE = 50;

    @Transactional(readOnly = true)
    public Page<CustomerSearchItemDto> searchByUsername(UUID me, String q, Pageable pageable) {
        String query = (q == null) ? "" : q.trim().toLowerCase();
        // Require at least 2 chars so a single letter can't enumerate a big slice of all users.
        if (query.length() < 2) {
            return Page.empty(pageable);
        }
        // Escape LIKE wildcards so '%'/'_' typed by the user match literally (a bare '%' must not
        // match every username). Paired with "escape '\'" in the query.
        String escaped = query.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");

        Pageable capped = pageable.getPageSize() > MAX_PAGE_SIZE
                ? PageRequest.of(pageable.getPageNumber(), MAX_PAGE_SIZE, pageable.getSort())
                : pageable;

        Page<Customer> page = customerRepository.searchByUsernamePrefix(escaped, capped);

        // exclude me
        List<Customer> customers = page.getContent().stream()
                .filter(c -> !c.getId().equals(me))
                .toList();

        if (customers.isEmpty()) {
            return new PageImpl<>(List.of(), capped, page.getTotalElements());
        }

        List<UUID> otherIds = customers.stream().map(Customer::getId).toList();
        List<CustomerFriendship> rels = friendshipRepository.findBetweenMeAndOthers(me, otherIds);

        Map<UUID, CustomerFriendship> byOtherId = rels.stream()
                .collect(Collectors.toMap(
                        f -> otherId(me, f),
                        Function.identity(),
                        (a, b) -> a
                ));

        List<CustomerSearchItemDto> dtoList = customers.stream()
                .map(c -> {
                    CustomerFriendship f = byOtherId.get(c.getId());
                    if (f == null) {
                        return new CustomerSearchItemDto(c.getId(), c.getUsername(), c.getDisplayName(),
                                null, false, false);
                    }
                    boolean requestedByMe = f.getRequestedBy().getId().equals(me);
                    boolean outgoing = f.getStatus() == FriendshipStatus.PENDING && requestedByMe;
                    boolean incoming = f.getStatus() == FriendshipStatus.PENDING && !requestedByMe;

                    return new CustomerSearchItemDto(
                            c.getId(),
                            c.getUsername(),
                            c.getDisplayName(),
                            f.getStatus(),
                            outgoing,
                            incoming
                    );
                })
                .toList();

        return new PageImpl<>(dtoList, capped, page.getTotalElements());
    }

    private UUID otherId(UUID me, CustomerFriendship f) {
        UUID a = f.getCustomerA().getId();
        UUID b = f.getCustomerB().getId();
        return me.equals(a) ? b : a;
    }
}
