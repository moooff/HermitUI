package issuetracker.model;

/** A project groups issues. */
public class Project {
    public final long id;
    public final String name;

    public Project(long id, String name) {
        this.id = id;
        this.name = name;
    }
}
