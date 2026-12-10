package issue.model;

/**
 * Workflow status of an issue.
 *
 * Only two kinds of move are legal: forward open -> in_progress -> done, and one step back
 * in_progress -> open. Anything else (open -> done, reopening a done issue, ...) is refused
 * by the service with HTTP 409.
 */
public enum Status {
    OPEN("open"),
    IN_PROGRESS("in_progress"),
    DONE("done");

    private final String value;

    Status(String value) {
        this.value = value;
    }

    /** Lower-case wire representation, used in JSON and query parameters. */
    public String value() {
        return value;
    }

    /** @return the status, or {@code null} when {@code raw} is not a known status. */
    public static Status parse(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim().toLowerCase();
        for (Status s : values()) {
            if (s.value.equals(v)) {
                return s;
            }
        }
        return null;
    }

    /** True when this status may move to {@code target}. */
    public boolean canMoveTo(Status target) {
        if (target == null) {
            return false;
        }
        return switch (this) {
            case OPEN -> target == IN_PROGRESS;
            case IN_PROGRESS -> target == DONE || target == OPEN;
            case DONE -> false;
        };
    }

    /** Human readable list of targets, used in error messages. */
    public String allowedTransitions() {
        return switch (this) {
            case OPEN -> "in_progress";
            case IN_PROGRESS -> "done or open";
            case DONE -> "none (done issues are final)";
        };
    }
}
