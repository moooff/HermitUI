package issue.model;

/**
 * Input for {@code PUT /api/issues/{id}} and {@code PATCH /api/issues/{id}/status}.
 *
 * <p>Every field is optional: {@code null} means "leave it unchanged". {@code status} follows the
 * workflow rules (open -> in_progress -> done, or in_progress -> open) and a different status is
 * refused with 409.</p>
 */
public record IssueUpdate(String title, String description, String priority, String status) {
}
