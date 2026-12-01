package tech.wenisch.gofer.service;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tech.wenisch.gofer.event.CatalogChangedEvent;

/** Closes pending requests as soon as the catalog can answer them. */
@Component
@RequiredArgsConstructor
public class RequestAutoFulfiller {

    private final RequestService requests;

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onCatalogChanged(CatalogChangedEvent event) {
        if ("deleted".equals(event.reason()) || "revoked".equals(event.reason())) {
            return;
        }
        requests.autoFulfillPending();
    }
}
