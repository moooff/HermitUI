package issuetracker.model;

/** A comment on an issue. */
public class Comment {
    public final long id;
    public final long issueId;
    public final String author;
    public final String body;
    public final long createdAt; // epoch milliseconds

    public Comment(long id, long issueId, String author, String body, long createdAt) {
        this.id = id;
        this.issueId = issueId;
        this.author = author;
        this.body = body;
        this.createdAt = createdAt;
    }
}
