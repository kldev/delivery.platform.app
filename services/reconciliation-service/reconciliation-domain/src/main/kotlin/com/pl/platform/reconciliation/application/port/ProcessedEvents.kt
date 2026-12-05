package com.pl.platform.reconciliation.application.port

import java.util.UUID

/** Inbox of consumed integration events, for idempotent consumers. */
interface ProcessedEvents {
    /**
     * Records the event at the start of the handler's transaction; false = it is already recorded, skip it.
     * Insert first, not check first: a second copy of the same event arriving at the same time waits on the
     * primary key until the first transaction ends and then gets false, instead of doing the work twice.
     * A rollback of the handler removes the record, so a redelivery can apply the event.
     */
    fun tryMarkProcessed(
        eventId: UUID,
        eventType: String,
    ): Boolean
}
