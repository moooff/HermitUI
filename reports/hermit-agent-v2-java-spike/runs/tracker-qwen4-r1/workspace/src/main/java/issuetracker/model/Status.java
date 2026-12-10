package issuetracker.model;

public enum Status {
    OPEN, IN_PROGRESS, DONE;

    public static Status parse(String s) {
        if (s == null) return null;
        String normalized = s.trim().toUpperCase().replace('-', '_');
        switch (normalized) {
            case "OPEN": return OPEN;
            case "IN_PROGRESS": return IN_PROGRESS;
            case "DONE": return DONE;
            default: return null;
        }
    }
}
