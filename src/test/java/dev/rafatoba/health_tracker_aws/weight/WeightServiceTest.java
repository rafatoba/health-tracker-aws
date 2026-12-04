package dev.rafatoba.health_tracker_aws.weight;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import dev.rafatoba.health_tracker_aws.common.ListQuery;
import dev.rafatoba.health_tracker_aws.common.NotFoundException;
import dev.rafatoba.health_tracker_aws.common.PageResponse;

import org.junit.jupiter.api.Test;

class WeightServiceTest {

    private static final Instant MEASURED_AT = Instant.parse("2026-12-01T07:30:00Z");

    private final WeightRepository repository = mock(WeightRepository.class);
    private final WeightService service = new WeightService(repository);

    @Test
    void createUsesTheUidOfTheCaller() {
        when(repository.create(eq("user-a"), any(Weight.class)))
                .thenReturn(new Weight("w1", MEASURED_AT, 82.4, "fasting", 1));

        Weight created = service.create("user-a", new WeightRequest(MEASURED_AT, 82.4, "fasting"));

        assertEquals("w1", created.id());
        assertEquals(82.4, created.weightKg());
        verify(repository).create(eq("user-a"), any(Weight.class));
        verifyNoMoreInteractions(repository);
    }

    @Test
    void listOnlyAsksForTheCallersData() {
        PageResponse<Weight> page = new PageResponse<>(List.of(), null);
        ListQuery query = ListQuery.firstPage(30);
        when(repository.list("user-a", query)).thenReturn(page);

        assertEquals(page, service.list("user-a", query));
        verify(repository).list("user-a", query);
        verifyNoMoreInteractions(repository);
    }

    @Test
    void updatePassesTheUidAndTheExpectedVersion() {
        when(repository.update(eq("user-a"), eq("w1"), any(Weight.class), eq(3L)))
                .thenReturn(new Weight("w1", MEASURED_AT, 82.0, null, 4));

        Weight updated = service.update("user-a", "w1", 3, new WeightRequest(MEASURED_AT, 82.0, null));

        assertEquals(4, updated.version());
        verify(repository).update(eq("user-a"), eq("w1"), any(Weight.class), eq(3L));
    }

    @Test
    void getThrowsNotFoundWhenTheWeightDoesNotExist() {
        when(repository.find("user-a", "missing")).thenReturn(Optional.empty());

        assertThrows(NotFoundException.class, () -> service.get("user-a", "missing"));
    }
}
