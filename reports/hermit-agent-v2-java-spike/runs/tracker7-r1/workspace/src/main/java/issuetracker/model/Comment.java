package issuetracker.model;

public class Comment {
    public long id;
    public long issueId;
    public String body;
    public String createdAt; // ISO-8601

    public Comment(long id, long issueId, String body, String createdAt) {
        this.id = id;
        this.issueId = issueId;
        this.body = body;
        this.createdAt = createdAt;
    }
}
