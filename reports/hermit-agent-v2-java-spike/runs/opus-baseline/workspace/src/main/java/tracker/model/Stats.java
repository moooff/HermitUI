package tracker.model;

public record Stats(long projectId, int open, int inProgress, int done) {
    public int total() { return open + inProgress + done; }
}
