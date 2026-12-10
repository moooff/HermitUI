package issue.model;

/** Priority of an issue: low, medium or high. */
public enum Priority {
    LOW("low"),
    MEDIUM("medium"),
    HIGH("high");

    private final String value;

    Priority(String value) {
        this.value = value;
    }

    public String value() {
        return value;
    }

    /** @return the priority, or {@code null} when {@code raw} is not a known priority. */
    public static Priority parse(String raw) {
        if (raw == null) {
            return null;
        }
        String v = raw.trim().toLowerCase();
        for (Priority p : values()) {
            if (p.value.equals(v)) {
                return p;
            }
        }
        return null;
    }
}
