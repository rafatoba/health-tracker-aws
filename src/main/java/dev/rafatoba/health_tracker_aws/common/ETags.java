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
     * Reads the version a write expects from its {@code If-Match} header. It only parses: it does not know the
     * current version. The comparison is done by the database as a condition of the write itself, so that
     * check and write are atomic.
     *
     * @throws PreconditionRequiredException without the header
     * @throws PreconditionFailedException   if the value cannot be one of our tags (a weak tag {@code W/"3"},
     *                                       {@code *} or anything that is not a number): it then matches no
     *                                       version, as RFC 9110 says
     */
    public static long parseIfMatch(String ifMatch) {
        if (ifMatch == null || ifMatch.isBlank()) {
            throw new PreconditionRequiredException("This request needs an If-Match header with the ETag of the item");
        }
        try {
            return Long.parseLong(unquote(ifMatch.trim()));
        } catch (NumberFormatException e) {
            throw new PreconditionFailedException("If-Match does not match the current version of the item");
        }
    }

    /**
     * Entity tags are quoted in HTTP ({@code If-Match: "3"}): this returns {@code 3}. An unquoted value is
     * returned as it is, to be lenient with clients that drop the quotes (Windows PowerShell 5.1 does when it
     * passes the header to {@code curl.exe}).
     */
    private static String unquote(String tag) {
        boolean quoted = tag.length() >= 2 && tag.startsWith("\"") && tag.endsWith("\"");
        return quoted ? tag.substring(1, tag.length() - 1) : tag;
    }
}
