package tracker.model;

public record Comment(long id, long issueId, String body, String createdAt) {
}
