package issuetracker.model;

public enum Priority {
    LOW, MEDIUM, HIGH;

    public static Priority parse(String s) {
        if (s == null) return null;
        String v = s.trim().toUpperCase();
        for (Priority p : values()) if (p.name().equals(v)) return p;
        return null;
    }
}
