package com.beta.loyalty.notification;

import com.beta.loyalty.repository.staff.StaffUserRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * Turns PushEvents into notifications. AFTER_COMMIT: nothing is sent for a change that was rolled
 * back (e.g. a confirm that failed on the points debit). @Async on the push pool: the request that
 * caused it doesn't wait for FCM.
 */
@Component
@RequiredArgsConstructor
public class PushEventListener {

    private final PushNotificationService push;
    private final StaffUserRepository staffUserRepository;

    @Async("pushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PushEvents.RedemptionDecided e) {
        push.toCustomer(e.customerId(), PushTexts.redemptionDecided(e));
    }

    @Async("pushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PushEvents.SplitReceived e) {
        push.toCustomer(e.recipientId(), PushTexts.splitReceived(e));
    }

    @Async("pushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PushEvents.FriendRequestReceived e) {
        push.toCustomer(e.recipientId(), PushTexts.friendRequest(e));
    }

    @Async("pushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PushEvents.FriendRequestAccepted e) {
        push.toCustomer(e.recipientId(), PushTexts.friendAccepted(e));
    }

    @Async("pushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PushEvents.StaffJoinDecided e) {
        push.toCustomer(e.customerId(), PushTexts.staffJoinDecided(e));
    }

    // Every active owner of the business.
    @Async("pushExecutor")
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void on(PushEvents.StaffJoinRequested e) {
        PushMessage msg = PushTexts.staffJoinRequested(e);
        staffUserRepository.findActiveOwnerIds(e.tenantId()).forEach(ownerId -> push.toStaff(ownerId, msg));
    }
}
