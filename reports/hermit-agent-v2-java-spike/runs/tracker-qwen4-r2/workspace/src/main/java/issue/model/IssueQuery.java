package issue.model;

/**
 * Filters and paging for {@code GET /api/projects/{id}/issues}.
 *
 * @param status   only issues with this status, {@code null} = all
 * @param priority only issues with this priority, {@code null} = all
 * @param q        free text searched in title and description (case-insensitive), null/blank = no search
 * @param limit    maximum rows, 1..200
 * @param offset   rows to skip, 0 or more
 */
public record IssueQuery(Status status, Priority priority, String q, int limit, int offset) {

    public static final int MAX_LIMIT = 200;
    public static final int DEFAULT_LIMIT = 50;

    public IssueQuery {
        if (limit <= 0 || limit > MAX_LIMIT) {
            limit = DEFAULT_LIMIT;
        }
        if (offset < 0) {
            offset = 0;
        }
        if (q != null) {
            q = q.trim();
            if (q.isEmpty()) {
                q = null;
            }
        }
    }

    /** True when any filter or search narrows the list. */
    public boolean hasFilters() {
        return status != null || priority != null || q != null;
    }
}
