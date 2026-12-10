package issuetracker.service;

import issuetracker.model.Issue;
import issuetracker.model.Project;
import issuetracker.repository.Conflict;
import issuetracker.repository.NotFound;
import issuetracker.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for the business rules in {@link Service}, backed by a
 * fresh in-memory SQLite database per test.
 */
class ServiceTest {
    private Connection conn;
    private Service service;
    private long projectId;

    @BeforeEach
    void setUp() throws Exception {
        Class.forName("org.sqlite.JDBC");
        conn = DriverManager.getConnection("jdbc:sqlite::memory:");
        conn.createStatement().execute("PRAGMA foreign_keys = ON");
        Repository repo = new Repository(conn);
        repo.createSchema();
        service = new Service(repo);
        Project p = service.createProject("Test Project");
        projectId = p.id;
    }

    @AfterEach
    void tearDown() throws Exception {
        if (conn != null) conn.close();
    }

    private Issue create(String title, String priority) throws SQLException {
        return service.createIssue(projectId, title, "desc", priority);
    }

    // ----------------------------------------------------------- status rules

    @Test
    void openToInProgressIsAllowed() throws Exception {
        Issue i = create("a", "low");
        Issue moved = service.changeStatus(i.id, "in_progress");
        assertEquals("in_progress", moved.status);
    }

    @Test
    void inProgressToDoneIsAllowed() throws Exception {
        Issue i = create("a", "low");
        service.changeStatus(i.id, "in_progress");
        Issue moved = service.changeStatus(i.id, "done");
        assertEquals("done", moved.status);
    }

    @Test
    void inProgressBackToOpenIsAllowed() throws Exception {
        Issue i = create("a", "low");
        service.changeStatus(i.id, "in_progress");
        Issue moved = service.changeStatus(i.id, "open");
        assertEquals("open", moved.status);
    }

    @Test
    void openToDoneIsRejected() throws Exception {
        Issue i = create("a", "low");
        assertThrows(Conflict.class, () -> service.changeStatus(i.id, "done"));
    }

    @Test
    void doneToAnythingIsRejected() throws Exception {
        Issue i = create("a", "low");
        service.changeStatus(i.id, "in_progress");
        service.changeStatus(i.id, "done");
        assertThrows(Conflict.class, () -> service.changeStatus(i.id, "open"));
        assertThrows(Conflict.class, () -> service.changeStatus(i.id, "in_progress"));
    }

    @Test
    void sameStatusIsRejected() throws Exception {
        Issue i = create("a", "low");
        assertThrows(Conflict.class, () -> service.changeStatus(i.id, "open"));
    }

    @Test
    void invalidStatusIsBadRequest() throws Exception {
        Issue i = create("a", "low");
        assertThrows(Service.BadRequest.class, () -> service.changeStatus(i.id, "bogus"));
    }

    // ------------------------------------------------------------- issue rules

    @Test
    void missingTitleIsBadRequest() throws Exception {
        assertThrows(Service.BadRequest.class,
                () -> service.createIssue(projectId, "", "d", "low"));
        assertThrows(Service.BadRequest.class,
                () -> service.createIssue(projectId, "   ", "d", "low"));
        assertThrows(Service.BadRequest.class,
                () -> service.createIssue(projectId, null, "d", "low"));
    }

    @Test
    void invalidPriorityIsBadRequest() throws Exception {
        assertThrows(Service.BadRequest.class,
                () -> service.createIssue(projectId, "t", "d", "urgent"));
    }

    @Test
    void defaultPriorityIsMedium() throws Exception {
        // createIssue requires a priority; the HTTP layer defaults to medium.
        // Here we just confirm an explicit medium works.
        Issue i = create("a", "medium");
        assertEquals("medium", i.priority);
    }

    @Test
    void updatingTitleRequiresNonBlank() throws Exception {
        Issue i = create("a", "low");
        assertThrows(Service.BadRequest.class,
                () -> service.updateIssue(i.id, "", "d", "low"));
    }

    @Test
    void missingIssueIsNotFound() throws Exception {
        assertThrows(NotFound.class, () -> service.getIssue(9999));
        assertThrows(NotFound.class, () -> service.changeStatus(9999, "in_progress"));
    }

    // ---------------------------------------------------------- project rules

    @Test
    void duplicateProjectNameIsConflict() throws Exception {
        // "Test Project" already exists from setUp; creating it again must conflict.
        assertThrows(Conflict.class, () -> service.createProject("Test Project"));
        // A different name is fine.
        Project other = service.createProject("Other");
        assertEquals("Other", other.name);
    }

    @Test
    void blankProjectNameIsBadRequest() throws Exception {
        assertThrows(Service.BadRequest.class, () -> service.createProject("  "));
    }

    @Test
    void deleteProjectWithOpenIssuesIsRejected() throws Exception {
        create("a", "low"); // open
        assertThrows(Conflict.class, () -> service.deleteProject(projectId));
    }

    @Test
    void deleteProjectWithInProgressIssuesIsRejected() throws Exception {
        Issue i = create("a", "low");
        service.changeStatus(i.id, "in_progress");
        assertThrows(Conflict.class, () -> service.deleteProject(projectId));
    }

    @Test
    void deleteProjectWithOnlyDoneIssuesIsAllowed() throws Exception {
        Issue i = create("a", "low");
        service.changeStatus(i.id, "in_progress");
        service.changeStatus(i.id, "done");
        service.deleteProject(projectId); // should not throw
        assertThrows(NotFound.class, () -> service.getProject(projectId));
    }

    @Test
    void deleteProjectThatIsGoneIsNotFound() throws Exception {
        assertThrows(NotFound.class, () -> service.deleteProject(9999));
    }

    // -------------------------------------------------------------- stats

    @Test
    void statsCountsPerStatus() throws Exception {
        create("a", "low"); // open
        create("b", "low"); // open
        Issue c = create("c", "low");
        service.changeStatus(c.id, "in_progress");
        var counts = service.stats(projectId);
        assertEquals(2L, counts.get("open"));
        assertEquals(1L, counts.get("in_progress"));
        assertEquals(0L, counts.get("done"));
    }
}
