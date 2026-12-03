package dev.rafatoba.health_tracker_aws.common;

/**
 * The item version as an HTTP entity tag: {@code ETag: "3"} in responses, {@code If-Match: "3"} in writes.
 */
public final class ETags {

    private ETags() {
    }

    /** Value for the {@code ETag} header; Spring adds the quotes. */
    public static String of(long version) {
        return Long.toString(version);
    }

    /**
     * The version a write expects, from its {@code If-Match} header. Throws
     * {@link PreconditionRequiredException} without the header, and {@link PreconditionFailedException} if it
     * cannot be one of our tags (it then matches no version, as RFC 9110 says).
     */
    public static long expectedVersion(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new PreconditionRequiredException("This request needs an If-Match header with the ETag of the item");
        }
        String tag = ifMatch.trim();
        if (tag.length() >= 2 && tag.startsWith("\"") && tag.endsWith("\"")) {
            tag = tag.substring(1, tag.length() - 1);
        }
        try {
            return Long.parseLong(tag);
        } catch (NumberFormatException e) {
            throw new PreconditionFailedException("If-Match does not match the current version of the item");
        }
    }
}
