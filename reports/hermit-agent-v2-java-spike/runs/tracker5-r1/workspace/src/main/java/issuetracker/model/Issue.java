package issuetracker.model;

/** An issue inside a project. */
public class Issue {
    public final long id;
    public final long projectId;
    public String title;
    public String description;
    public String priority;   // low | medium | high
    public String status;     // open | in_progress | done
    public final long createdAt; // epoch milliseconds

    public Issue(long id, long projectId, String title, String description,
                 String priority, String status, long createdAt) {
        this.id = id;
        this.projectId = projectId;
        this.title = title;
        this.description = description;
        this.priority = priority;
        this.status = status;
        this.createdAt = createdAt;
    }
}
