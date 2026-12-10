package issue.model;

/**
 * Input for {@code POST /api/projects/{id}/issues}.
 *
 * @param title       required, non-blank, at most 500 characters
 * @param description free text (may be null or empty)
 * @param priority    low / medium / high, defaults to medium when omitted
 * @param status      must be {@code open} when omitted
 */
public record IssueInput(String title, String description, String priority, String status) {
}
