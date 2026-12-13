package dev.rafatoba.health_tracker_aws.reminder;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import dev.rafatoba.health_tracker_aws.common.InvalidRequestException;
import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;
import dev.rafatoba.health_tracker_aws.common.ServiceUnavailableException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Keeps the item and its schedule consistent. DynamoDB and EventBridge Scheduler cannot be written in one
 * transaction, so the order of the steps decides what a failure leaves behind:
 *
 * <ul>
 *   <li>Create: item first, then schedule. If the schedule fails, the item is deleted again (compensation)
 *       and the client gets 503, so there is never a reminder that will not be sent.</li>
 *   <li>Delete: item first, then schedule. If the schedule cannot be cancelled, the client still gets 204:
 *       the schedule may still fire, and the worker will ignore reminders that no longer exist.</li>
 * </ul>
 */
@Service
class ReminderService {

    /** Leaves time to create the schedule before it is due. */
    static final Duration MIN_LEAD_TIME = Duration.ofMinutes(1);

    private static final Logger log = LoggerFactory.getLogger(ReminderService.class);

    private final ReminderRepository repository;
    private final ReminderScheduler scheduler;
    private final Clock clock;

    ReminderService(ReminderRepository repository, ReminderScheduler scheduler, Clock clock) {
        this.repository = repository;
        this.scheduler = scheduler;
        this.clock = clock;
    }

    PageResponse<Reminder> list(String uid, ListQuery query) {
        return repository.list(uid, query);
    }

    Reminder get(String uid, String id) {
        return repository.find(uid, id).orElseThrow(() -> new NotFoundException("Reminder not found: " + id));
    }

    /**
     * Saves the reminder and schedules it. Returns it as stored, not as received.
     *
     * @throws InvalidRequestException     if {@code dueAt} is less than {@link #MIN_LEAD_TIME} ahead
     * @throws ServiceUnavailableException if the schedule could not be created
     */
    Reminder create(String uid, ReminderRequest request) {
        Instant earliest = clock.instant().plus(MIN_LEAD_TIME);
        if (request.dueAt().isBefore(earliest)) {
            throw new InvalidRequestException("dueAt must be at least 1 minute in the future");
        }

        Reminder created = repository.create(uid,
                new Reminder(null, request.text(), request.dueAt(), ReminderStatus.SCHEDULED, null, 0));
        try {
            scheduler.schedule(uid, created);
        } catch (RuntimeException scheduleError) {
            undoCreate(uid, created.id(), scheduleError);
            throw new ServiceUnavailableException(
                    "The reminder could not be scheduled. Try again later", scheduleError);
        }
        return created;
    }

    /** Throws {@link NotFoundException} if missing. A failure to cancel the schedule is only logged. */
    void delete(String uid, String id) {
        repository.delete(uid, id);
        try {
            scheduler.cancel(id);
        } catch (RuntimeException e) {
            log.warn("Reminder {} deleted but its schedule could not be cancelled; it may still fire", id, e);
        }
    }

    /** Compensation: deletes the item whose schedule failed. If that fails too, both errors are logged. */
    private void undoCreate(String uid, String id, RuntimeException scheduleError) {
        log.error("Could not schedule reminder {}; deleting its item", id, scheduleError);
        try {
            repository.delete(uid, id);
        } catch (RuntimeException deleteError) {
            log.error("Could not delete reminder {} after its schedule failed: it stays saved without a schedule"
                    + " (schedule error: {})", id, scheduleError.toString(), deleteError);
        }
    }
}
