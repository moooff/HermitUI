package issue.model;

/**
 * A project owns issues.
 *
 * @param id         database id
 * @param name       unique project name (case-insensitive)
 * @param createdAt  ISO-8601 timestamp, e.g. 2026-01-01T12:34:56Z
 * @param issueCount number of issues in the project (filled in by the repository)
 */
public record Project(long id, String name, String createdAt, int issueCount) {
}
