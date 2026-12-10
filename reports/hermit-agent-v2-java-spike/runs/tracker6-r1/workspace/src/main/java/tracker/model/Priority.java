package tracker.model;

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

    public static Priority fromString(String s) {
        if (s == null) return null;
        for (Priority p : values()) {
            if (p.value.equals(s)) return p;
        }
        return null;
    }
}
