package tracker.model;

/** Issue workflow status. Transitions: open -> in_progress -> done, in_progress -> open. */
public enum Status {
    OPEN("open"),
    IN_PROGRESS("in_progress"),
    DONE("done");

    private final String value;

    Status(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    public static Status fromString(String s) {
        if (s == null) return null;
        for (Status st : values()) {
            if (st.value.equals(s)) return st;
        }
        return null;
    }

    /** True if moving from this status to {@code to} is allowed by the workflow. */
    public boolean canTransitionTo(Status to) {
        return switch (this) {
            case OPEN -> to == IN_PROGRESS;
            case IN_PROGRESS -> to == DONE || to == OPEN;
            case DONE -> false;
        };
    }
}
