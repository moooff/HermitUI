package issuetracker.model;

import java.time.Instant;

/** A comment on an issue. */
public class Comment {
    private long id;
    private long issueId;
    private String author;
    private String body;
    private Instant createdAt;

    public Comment() {}

    public long getId() { return id; }
    public void setId(long id) { this.id = id; }
    public long getIssueId() { return issueId; }
    public void setIssueId(long issueId) { this.issueId = issueId; }
    public String getAuthor() { return author; }
    public void setAuthor(String author) { this.author = author; }
    public String getBody() { return body; }
    public void setBody(String body) { this.body = body; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
}
