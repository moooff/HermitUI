package tracker.model;

import java.util.Optional;

public enum Priority {
    LOW("low"), MEDIUM("medium"), HIGH("high");

    private final String wire;

    Priority(String wire) { this.wire = wire; }

    public String wire() { return wire; }

    public static Optional<Priority> parse(String s) {
        for (Priority p : values()) if (p.wire.equals(s)) return Optional.of(p);
        return Optional.empty();
    }
}
