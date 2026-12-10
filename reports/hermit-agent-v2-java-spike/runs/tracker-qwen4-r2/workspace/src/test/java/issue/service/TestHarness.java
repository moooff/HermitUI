package issue.service;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import issue.repository.Database;

/**
 * Builds the service layer on a fresh temporary database, so every unit test starts from an empty
 * schema and leaves nothing behind.
 */
public final class TestHarness {

    private final Database db;
    private final Path file;
    public final ProjectService projects;
    public final IssueService issues;
    public final CommentService comments;

    public TestHarness() {
        try {
            file = Files.createTempFile("issue-tracker-test-", ".db");
            Files.deleteIfExists(file);
            db = new Database(file.toString());
            projects = new ProjectService(db);
            issues = new IssueService(db);
            comments = new CommentService(db);
        } catch (Exception e) {
            throw new IllegalStateException("could not open a temporary database", e);
        }
    }

    /** Closes the database and removes the temporary file. */
    public void close() {
        try {
            db.close();
        } catch (Exception ignored) {
            // ignore
        }
        try {
            Files.deleteIfExists(file);
        } catch (Exception ignored) {
            // ignore
        }
    }

    /** Convenience for tests that only need a project id. */
    public long newProject(String name) {
        return projects.create(new issue.model.ProjectInput(name)).id();
    }
}
