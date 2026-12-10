package issue.model;

/**
 * A comment on an issue.
 *
 * @param id        database id
 * @param issueId   the issue it belongs to
 * @param body      non-blank text
 * @param author    display name, defaults to "anonymous"
 * @param createdAt ISO-8601 timestamp
 */
public record Comment(long id, long issueId, String body, String author, String createdAt) {
}
