package tracker.model;

public class Project {
    public long id;
    public String name;
    public long createdAt;

    public Project() {}

    public Project(long id, String name, long createdAt) {
        this.id = id;
        this.name = name;
        this.createdAt = createdAt;
    }
}
