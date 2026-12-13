package dev.rafatoba.health_tracker_aws.reminder;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import dev.rafatoba.health_tracker_aws.common.InvalidRequestException;
import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;
import dev.rafatoba.health_tracker_aws.common.ServiceUnavailableException;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;

class ReminderServiceTest {

    private static final Instant NOW = Instant.parse("2026-12-10T09:00:00Z");
    private static final Instant DUE_AT = Instant.parse("2026-12-15T09:00:00Z");
    private static final Reminder SAVED = new Reminder("r1", "Take the pill", DUE_AT, ReminderStatus.SCHEDULED, null, 1);

    private final ReminderRepository repository = mock(ReminderRepository.class);
    private final ReminderScheduler scheduler = mock(ReminderScheduler.class);
    private final ReminderService service =
            new ReminderService(repository, scheduler, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    void createSavesTheItemAndThenSchedulesItForTheCaller() {
        when(repository.create(eq("user-a"), any(Reminder.class))).thenReturn(SAVED);

        Reminder created = service.create("user-a", new ReminderRequest("Take the pill", DUE_AT));

        assertEquals(SAVED, created);
        InOrder order = inOrder(repository, scheduler);
        order.verify(repository).create(eq("user-a"), any(Reminder.class));
        order.verify(scheduler).schedule("user-a", SAVED);
        verifyNoMoreInteractions(repository, scheduler);
    }

    @Test
    void createStoresTheReminderAsScheduled() {
        when(repository.create(eq("user-a"), any(Reminder.class))).thenReturn(SAVED);

        service.create("user-a", new ReminderRequest("Take the pill", DUE_AT));

        ArgumentCaptor<Reminder> stored = ArgumentCaptor.forClass(Reminder.class);
        verify(repository).create(eq("user-a"), stored.capture());
        assertEquals(new Reminder(null, "Take the pill", DUE_AT, ReminderStatus.SCHEDULED, null, 0), stored.getValue());
    }

    @Test
    void whenSchedulingFailsTheItemIsDeletedAndTheServiceIsUnavailable() {
        when(repository.create(eq("user-a"), any(Reminder.class))).thenReturn(SAVED);
        RuntimeException schedulerDown = new RuntimeException("Scheduler is down");
        doThrow(schedulerDown).when(scheduler).schedule("user-a", SAVED);

        ServiceUnavailableException thrown = assertThrows(ServiceUnavailableException.class,
                () -> service.create("user-a", new ReminderRequest("Take the pill", DUE_AT)));

        assertEquals(schedulerDown, thrown.getCause());
        verify(repository).delete("user-a", "r1");
    }

    @Test
    void whenTheCompensationFailsTooTheServiceIsStillUnavailable() {
        when(repository.create(eq("user-a"), any(Reminder.class))).thenReturn(SAVED);
        doThrow(new RuntimeException("Scheduler is down")).when(scheduler).schedule("user-a", SAVED);
        doThrow(new RuntimeException("DynamoDB is down")).when(repository).delete("user-a", "r1");

        assertThrows(ServiceUnavailableException.class,
                () -> service.create("user-a", new ReminderRequest("Take the pill", DUE_AT)));

        verify(repository).delete("user-a", "r1");
    }

    @Test
    void createRejectsADueAtInThePast() {
        assertThrows(InvalidRequestException.class,
                () -> service.create("user-a", new ReminderRequest("Too late", NOW.minusSeconds(1))));

        verifyNoInteractions(repository, scheduler);
    }

    @Test
    void createRejectsADueAtLessThanOneMinuteAhead() {
        assertThrows(InvalidRequestException.class,
                () -> service.create("user-a", new ReminderRequest("Too soon", NOW.plusSeconds(59))));

        verifyNoInteractions(repository, scheduler);
    }

    @Test
    void createAcceptsADueAtExactlyOneMinuteAhead() {
        when(repository.create(eq("user-a"), any(Reminder.class))).thenReturn(SAVED);

        assertDoesNotThrow(() -> service.create("user-a", new ReminderRequest("Just in time", NOW.plusSeconds(60))));
    }

    @Test
    void deleteRemovesTheItemAndThenCancelsTheSchedule() {
        service.delete("user-a", "r1");

        InOrder order = inOrder(repository, scheduler);
        order.verify(repository).delete("user-a", "r1");
        order.verify(scheduler).cancel("r1");
    }

    @Test
    void deleteIgnoresAFailureToCancelTheSchedule() {
        doThrow(new RuntimeException("Scheduler is down")).when(scheduler).cancel("r1");

        assertDoesNotThrow(() -> service.delete("user-a", "r1"));

        verify(repository).delete("user-a", "r1");
    }

    @Test
    void deleteOfAMissingReminderDoesNotTouchTheScheduler() {
        doThrow(new NotFoundException("Not found")).when(repository).delete("user-a", "missing");

        assertThrows(NotFoundException.class, () -> service.delete("user-a", "missing"));

        verifyNoInteractions(scheduler);
    }

    @Test
    void listOnlyAsksForTheCallersData() {
        PageResponse<Reminder> page = new PageResponse<>(List.of(SAVED), null);
        ListQuery query = ListQuery.firstPage(30);
        when(repository.list("user-a", query)).thenReturn(page);

        assertEquals(page, service.list("user-a", query));
        verify(repository).list("user-a", query);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void getThrowsNotFoundWhenTheReminderDoesNotExist() {
        when(repository.find("user-a", "missing")).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.get("user-a", "missing"));
    }
}
