package dev.rafatoba.health_tracker_aws.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class ETagsTest {

    @Test
    void readsTheVersionFromAQuotedOrUnquotedTag() {
        assertEquals(3, ETags.parseIfMatch("\"3\""));
        assertEquals(3, ETags.parseIfMatch("3"));
    }

    @Test
    void requiresTheHeader() {
        assertThrows(PreconditionRequiredException.class, () -> ETags.parseIfMatch(null));
        assertThrows(PreconditionRequiredException.class, () -> ETags.parseIfMatch(" "));
    }

    @Test
    void aTagThatIsNotOursMatchesNoVersion() {
        assertThrows(PreconditionFailedException.class, () -> ETags.parseIfMatch("\"abc\""));
        assertThrows(PreconditionFailedException.class, () -> ETags.parseIfMatch("*"));
        assertThrows(PreconditionFailedException.class, () -> ETags.parseIfMatch("W/\"3\""));
    }
}
