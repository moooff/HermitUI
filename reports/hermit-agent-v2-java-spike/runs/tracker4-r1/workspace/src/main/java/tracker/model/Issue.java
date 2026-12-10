package tracker.model;

public class Issue {
    public long id;
    public long projectId;
    public String title;
    public String description;
    public String priority;   // low | medium | high
    public String status;     // open | in_progress | done
    public long createdAt;

    public Issue() {}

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
