package dev.rafatoba.health_tracker_aws.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class ListQueryTest {

    @Test
    void clampsTheLimit() {
        assertEquals(1, ListQuery.firstPage(0).limit());
        assertEquals(ListQuery.MAX_LIMIT, ListQuery.firstPage(1000).limit());
    }

    @Test
    void rejectsAnInvertedRange() {
        Instant later = Instant.parse("2026-12-02T00:00:00Z");
        Instant earlier = Instant.parse("2026-12-01T00:00:00Z");

        assertThrows(InvalidRequestException.class, () -> new ListQuery(later, earlier, 30, null));
    }

    @Test
    void treatsABlankCursorAsTheFirstPage() {
        assertNull(new ListQuery(null, null, 30, " ").cursor());
    }
}
