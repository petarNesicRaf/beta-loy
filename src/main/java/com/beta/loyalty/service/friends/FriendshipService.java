package com.beta.loyalty.service.friends;

import com.beta.loyalty.repository.customer.CustomerRepository;
import com.beta.loyalty.domain.Customer;
import com.beta.loyalty.domain.CustomerFriendship;
import com.beta.loyalty.domain.enums.FriendshipStatus;
import com.beta.loyalty.dto.friends.FriendshipDto;
import com.beta.loyalty.dto.friends.FriendshipPair;
import com.beta.loyalty.repository.friends.CustomerFriendshipRepository;
import com.beta.loyalty.exception.ConflictException;
import com.beta.loyalty.exception.NotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class FriendshipService {
    private final CustomerRepository customerRepository;
    private final CustomerFriendshipRepository friendshipRepository;
    private final org.springframework.context.ApplicationEventPublisher events;


    @Transactional
    public FriendshipDto sendRequest(UUID me, UUID targetCustomerId) {
        if (targetCustomerId == null) throw new IllegalArgumentException("targetCustomerId is required");
        if (me.equals(targetCustomerId)) throw new IllegalArgumentException("Cannot friend yourself");

        Customer meEntity = customerRepository.findById(me)
                .orElseThrow(() -> new NotFoundException("Customer not found: me"));
        Customer target = customerRepository.findById(targetCustomerId)
                .orElseThrow(() -> new NotFoundException("Customer not found: target"));

        FriendshipPair.Pair pair = FriendshipPair.canonical(me, targetCustomerId);

        CustomerFriendship existing = friendshipRepository
                .findByCustomerAIdAndCustomerBId(pair.a(), pair.b())
                .orElse(null);

        if (existing != null) {
            if (existing.getStatus() == FriendshipStatus.ACCEPTED) {
                return toDto(me, existing);
            }
            if (existing.getStatus() == FriendshipStatus.PENDING) {
                return toDto(me, existing);
            }
            if (existing.getStatus() == FriendshipStatus.BLOCKED) {
                throw new ConflictException("Friendship is blocked");
            }

            // For DECLINED you can either re-open or block re-request.
            // Here: re-open as PENDING.
            existing.setStatus(FriendshipStatus.PENDING);
            existing.setRequestedBy(meEntity);
            existing.setRespondedAt(null);
            CustomerFriendship reopened = friendshipRepository.save(existing);
            events.publishEvent(new com.beta.loyalty.notification.PushEvents.FriendRequestReceived(targetCustomerId, me, reopened.getId(), nameOf(meEntity)));
            return toDto(me, reopened);
        }

        CustomerFriendship f = new CustomerFriendship();
        f.setCustomerA(customerRepository.getReferenceById(pair.a()));
        f.setCustomerB(customerRepository.getReferenceById(pair.b()));
        f.setStatus(FriendshipStatus.PENDING);
        f.setRequestedBy(meEntity);
        f.setRespondedAt(null);

        CustomerFriendship saved = friendshipRepository.save(f);
        events.publishEvent(new com.beta.loyalty.notification.PushEvents.FriendRequestReceived(targetCustomerId, me, saved.getId(), nameOf(meEntity)));
        return toDto(me, saved);
    }

    private static String nameOf(Customer c) {
        return c.getDisplayName() != null ? c.getDisplayName() : c.getUsername();
    }

    @Transactional
    public FriendshipDto accept(UUID me, UUID friendshipId) {
        CustomerFriendship f = friendshipRepository.findById(friendshipId)
                .orElseThrow(() -> new NotFoundException("Friendship not found"));

        ensureParticipant(me, f);

        if (f.getStatus() != FriendshipStatus.PENDING) {
            return toDto(me, f);
        }
        if (f.getRequestedBy().getId().equals(me)) {
            throw new IllegalArgumentException("You cannot accept your own request");
        }

        f.setStatus(FriendshipStatus.ACCEPTED);
        f.setRespondedAt(OffsetDateTime.now());
        CustomerFriendship saved = friendshipRepository.save(f);
        Customer accepter = f.getCustomerA().getId().equals(me) ? f.getCustomerA() : f.getCustomerB();
        events.publishEvent(new com.beta.loyalty.notification.PushEvents.FriendRequestAccepted(f.getRequestedBy().getId(), saved.getId(), nameOf(accepter)));
        return toDto(me, saved);
    }

    @Transactional
    public FriendshipDto decline(UUID me, UUID friendshipId) {
        CustomerFriendship f = friendshipRepository.findById(friendshipId)
                .orElseThrow(() -> new NotFoundException("Friendship not found"));

        ensureParticipant(me, f);

        if (f.getStatus() != FriendshipStatus.PENDING) {
            return toDto(me, f);
        }
        if (f.getRequestedBy().getId().equals(me)) {
            throw new IllegalArgumentException("You cannot decline your own request (cancel instead)");
        }

        f.setStatus(FriendshipStatus.DECLINED);
        f.setRespondedAt(OffsetDateTime.now());
        return toDto(me, friendshipRepository.save(f));
    }

    @Transactional
    public FriendshipDto cancel(UUID me, UUID friendshipId) {
        CustomerFriendship f = friendshipRepository.findById(friendshipId)
                .orElseThrow(() -> new NotFoundException("Friendship not found"));

        ensureParticipant(me, f);

        if (f.getStatus() != FriendshipStatus.PENDING) {
            return toDto(me, f);
        }
        if (!f.getRequestedBy().getId().equals(me)) {
            throw new IllegalArgumentException("Only requester can cancel");
        }

        // Canceling removes the request entirely, so it doesn't linger looking like the other
        // side declined - and the pair is free to send a fresh request later.
        FriendshipDto dto = toDto(me, f);
        friendshipRepository.delete(f);
        return dto;
    }

    @Transactional(readOnly = true)
    public Page<FriendshipDto> listAccepted(UUID me, Pageable pageable) {
        return friendshipRepository.findMineByStatus(me, FriendshipStatus.ACCEPTED, pageable)
                .map(f -> toDto(me, f));
    }

    @Transactional(readOnly = true)
    public Page<FriendshipDto> listIncomingPending(UUID me, Pageable pageable) {
        return friendshipRepository.findIncomingPending(me, pageable)
                .map(f -> toDto(me, f));
    }

    @Transactional(readOnly = true)
    public Page<FriendshipDto> listOutgoingPending(UUID me, Pageable pageable) {
        return friendshipRepository.findOutgoingPending(me, pageable)
                .map(f -> toDto(me, f));
    }

    private void ensureParticipant(UUID me, CustomerFriendship f) {
        UUID a = f.getCustomerA().getId();
        UUID b = f.getCustomerB().getId();
        if (!me.equals(a) && !me.equals(b)) {
            throw new IllegalArgumentException("Not a participant of this friendship");
        }
    }

    private FriendshipDto toDto(UUID me, CustomerFriendship f) {
        UUID otherId = me.equals(f.getCustomerA().getId()) ? f.getCustomerB().getId() : f.getCustomerA().getId();
        Customer other = me.equals(f.getCustomerA().getId()) ? f.getCustomerB() : f.getCustomerA();

        boolean requestedByMe = f.getRequestedBy().getId().equals(me);

        return new FriendshipDto(
                f.getId(),
                otherId,
                other.getUsername(),
                other.getDisplayName(),
                f.getStatus(),
                requestedByMe,
                f.getRespondedAt()
        );
    }
}
