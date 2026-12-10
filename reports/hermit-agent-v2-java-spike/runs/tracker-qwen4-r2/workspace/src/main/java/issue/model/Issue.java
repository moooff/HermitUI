package issue.model;

/**
 * An issue inside a project.
 *
 * @param id          database id
 * @param projectId   owning project
 * @param title       required, non-blank
 * @param description free text, may be empty
 * @param priority    low / medium / high
 * @param status      open / in_progress / done
 * @param createdAt   ISO-8601 timestamp
 * @param updatedAt   ISO-8601 timestamp of the last change
 */
public record Issue(long id, long projectId, String title, String description, Priority priority,
                    Status status, String createdAt, String updatedAt) {

    /** True when this issue may be moved to {@code target}. */
    public boolean canMoveTo(Status target) {
        return status.canMoveTo(target);
    }

    /** Statuses this issue may move to, used in error messages. */
    public String allowedTransitions() {
        return status.allowedTransitions();
    }
}
