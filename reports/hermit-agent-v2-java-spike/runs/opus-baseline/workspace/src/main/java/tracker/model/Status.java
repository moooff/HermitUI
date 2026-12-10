package tracker.model;

import java.util.Optional;
import java.util.Set;

/** Issue workflow: open -> in_progress -> done, and in_progress -> open. */
public enum Status {
    OPEN("open"), IN_PROGRESS("in_progress"), DONE("done");

    private final String wire;

    Status(String wire) { this.wire = wire; }

    public String wire() { return wire; }

    public static Optional<Status> parse(String s) {
        for (Status st : values()) if (st.wire.equals(s)) return Optional.of(st);
        return Optional.empty();
    }

    /** The statuses an issue in this status may move to. */
    public Set<Status> next() {
        return switch (this) {
            case OPEN -> Set.of(IN_PROGRESS);
            case IN_PROGRESS -> Set.of(DONE, OPEN);
            case DONE -> Set.of();
        };
    }

    public boolean canMoveTo(Status target) { return next().contains(target); }
}
