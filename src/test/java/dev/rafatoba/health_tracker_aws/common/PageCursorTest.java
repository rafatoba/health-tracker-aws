package dev.rafatoba.health_tracker_aws.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class PageCursorTest {

    @Test
    void decodesWhatItEncodes() {
        PageCursor cursor = new PageCursor("2026-12-01T07:30:00.000Z", "w1");

        assertEquals(cursor, PageCursor.decode(cursor.encode()));
    }

    @Test
    void rejectsTextThatIsNotACursor() {
        assertThrows(InvalidRequestException.class, () -> PageCursor.decode("not a cursor!"));
        assertThrows(InvalidRequestException.class, () -> PageCursor.decode(new PageCursor("", "w1").encode()));
    }
}
