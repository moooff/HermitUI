package tracker.model;

public class Comment {
    public long id;
    public long issueId;
    public String body;
    public long createdAt;

    public Comment() {}

    public Comment(long id, long issueId, String body, long createdAt) {
        this.id = id;
        this.issueId = issueId;
        this.body = body;
        this.createdAt = createdAt;
    }
}
