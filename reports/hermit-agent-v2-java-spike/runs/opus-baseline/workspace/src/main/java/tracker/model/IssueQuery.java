package tracker.model;

/** Filters and paging for listing a project's issues; null means "any". */
public record IssueQuery(Status status, Priority priority, String text, int limit, int offset) {
    public static final int DEFAULT_LIMIT = 50;
    public static final int MAX_LIMIT = 200;
}
