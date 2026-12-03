package dev.rafatoba.health_tracker_aws.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ETagsTest {

    @Test
    void readsTheVersionFromAQuotedOrUnquotedTag() {
        assertEquals(3, ETags.expectedVersion("\"3\""));
        assertEquals(3, ETags.expectedVersion("3"));
    }

    @Test
    void requiresTheHeader() {
        assertThrows(PreconditionRequiredException.class, () -> ETags.expectedVersion(null));
        assertThrows(PreconditionRequiredException.class, () -> ETags.expectedVersion(" "));
    }

    @Test
    void aTagThatIsNotOursMatchesNoVersion() {
        assertThrows(PreconditionFailedException.class, () -> ETags.expectedVersion("\"abc\""));
        assertThrows(PreconditionFailedException.class, () -> ETags.expectedVersion("*"));
    }
}
