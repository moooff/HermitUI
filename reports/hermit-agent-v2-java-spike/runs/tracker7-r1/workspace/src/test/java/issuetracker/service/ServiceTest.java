package issuetracker.service;

import issuetracker.model.Issue;
import issuetracker.repository.CommentRepository;
import issuetracker.repository.Database;
import issuetracker.repository.IssueRepository;
import issuetracker.repository.ProjectRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for the business rules in the service layer. */
class ServiceTest {

    private Path dbFile;
    private ProjectService projects;
    private IssueService issues;
    private CommentService comments;

    @BeforeEach
    void setUp() throws Exception {
        dbFile = Files.createTempFile("issue-tracker-test", ".db");
        Database db = new Database("jdbc:sqlite:" + dbFile);
        ProjectRepository projectRepo = new ProjectRepository(db);
        IssueRepository issueRepo = new IssueRepository(db);
        CommentRepository commentRepo = new CommentRepository(db);
        projects = new ProjectService(projectRepo);
        issues = new IssueService(issueRepo, projectRepo);
        comments = new CommentService(commentRepo, issueRepo);
    }

    @AfterEach
    void tearDown() throws Exception {
        Files.deleteIfExists(dbFile);
    }

    private long newProject() {
        return projects.create("p" + System.nanoTime()).id;
    }

    // ---------- projects ----------

    @Test
    void createProjectRequiresName() {
        assertThrows(ServiceException.class, () -> projects.create("   "));
        assertThrows(ServiceException.class, () -> projects.create(null));
    }

    @Test
    void duplicateProjectNameIsRejected() {
        projects.create("alpha");
        ServiceException e = assertThrows(ServiceException.class, () -> projects.create("alpha"));
        assertEquals(409, e.status);
    }

    @Test
    void renamingToExistingNameIsRejected() {
        projects.create("alpha");
        long b = projects.create("beta").id;
        ServiceException e = assertThrows(ServiceException.class, () -> projects.rename(b, "alpha"));
        assertEquals(409, e.status);
    }

    @Test
    void deletingProjectWithOpenIssuesIsRejected() {
        long pid = newProject();
        issues.create(pid, "still open", "", "low");
        ServiceException e = assertThrows(ServiceException.class, () -> projects.delete(pid));
        assertEquals(409, e.status);
        assertTrue(e.getMessage().contains("not done"));
    }

    @Test
    void deletingProjectWithOnlyDoneIssuesIsAllowed() {
        long pid = newProject();
        long iid = issues.create(pid, "finished", "", "low").id;
        issues.setStatus(iid, "in_progress");
        issues.setStatus(iid, "done");
        assertDoesNotThrow(() -> projects.delete(pid));
        assertThrows(ServiceException.class, () -> projects.get(pid));
    }

    @Test
    void gettingUnknownProjectIs404() {
        ServiceException e = assertThrows(ServiceException.class, () -> projects.get(999));
        assertEquals(404, e.status);
    }

    // ---------- issues ----------

    @Test
    void creatingIssueRequiresTitle() {
        long pid = newProject();
        assertThrows(ServiceException.class, () -> issues.create(pid, "", "", "low"));
        assertThrows(ServiceException.class, () -> issues.create(pid, "  ", "", "low"));
        assertThrows(ServiceException.class, () -> issues.create(pid, null, "", "low"));
    }

    @Test
    void creatingIssueRejectsBadPriority() {
        long pid = newProject();
        ServiceException e = assertThrows(ServiceException.class, () -> issues.create(pid, "t", "", "urgent"));
        assertEquals(400, e.status);
    }

    @Test
    void creatingIssueInUnknownProjectIs404() {
        assertThrows(ServiceException.class, () -> issues.create(999, "t", "", "low"));
    }

    @Test
    void defaultPriorityIsMedium() {
        long pid = newProject();
        Issue i = issues.create(pid, "t", "", null);
        assertEquals("medium", i.priority);
        assertEquals("open", i.status);
    }

    @Test
    void allowedStatusMoves() {
        long pid = newProject();
        long id = issues.create(pid, "t", "", "low").id;
        assertEquals("in_progress", issues.setStatus(id, "in_progress").status);
        assertEquals("done", issues.setStatus(id, "done").status);
    }

    @Test
    void inProgressCanGoBackToOpen() {
        long pid = newProject();
        long id = issues.create(pid, "t", "", "low").id;
        issues.setStatus(id, "in_progress");
        assertEquals("open", issues.setStatus(id, "open").status);
    }

    @Test
    void disallowedStatusMovesAreRejected() {
        long pid = newProject();
        long id = issues.create(pid, "t", "", "low").id;

        // open -> done skips in_progress
        ServiceException e1 = assertThrows(ServiceException.class, () -> issues.setStatus(id, "done"));
        assertEquals(409, e1.status);
        assertTrue(e1.getMessage().contains("can't move"));

        // open -> open is a no-op, not an error
        assertEquals("open", issues.setStatus(id, "open").status);

        issues.setStatus(id, "in_progress");
        issues.setStatus(id, "done");

        // done -> anything is rejected
        assertThrows(ServiceException.class, () -> issues.setStatus(id, "open"));
        assertThrows(ServiceException.class, () -> issues.setStatus(id, "in_progress"));
    }

    @Test
    void unknownStatusIs400() {
        long pid = newProject();
        long id = issues.create(pid, "t", "", "low").id;
        ServiceException e = assertThrows(ServiceException.class, () -> issues.setStatus(id, "closed"));
        assertEquals(400, e.status);
    }

    @Test
    void updatingIssueRequiresTitle() {
        long pid = newProject();
        long id = issues.create(pid, "t", "", "low").id;
        assertThrows(ServiceException.class, () -> issues.update(id, "", null, null));
        assertThrows(ServiceException.class, () -> issues.update(id, "  ", null, null));
    }

    @Test
    void updatingIssueChangesFields() {
        long pid = newProject();
        long id = issues.create(pid, "old", "old desc", "low").id;
        Issue updated = issues.update(id, "new", "new desc", "high");
        assertEquals("new", updated.title);
        assertEquals("new desc", updated.description);
        assertEquals("high", updated.priority);
    }

    @Test
    void deletingUnknownIssueIs404() {
        assertThrows(ServiceException.class, () -> issues.delete(999));
    }

    @Test
    void listFiltersByStatusPriorityAndText() {
        long pid = newProject();
        issues.create(pid, "login bug", "user cannot log in", "high");
        issues.create(pid, "typos", "fix typos in docs", "low");
        long done = issues.create(pid, "setup", "initial setup", "medium").id;
        issues.setStatus(done, "in_progress");
        issues.setStatus(done, "done");

        assertEquals(3, issues.list(pid, null, null, null, 100, 0).size());
        assertEquals(2, issues.list(pid, "open", null, null, 100, 0).size());
        assertEquals(1, issues.list(pid, "done", null, null, 100, 0).size());
        assertEquals(1, issues.list(pid, null, "high", null, 100, 0).size());
        assertEquals(1, issues.list(pid, null, null, "login", 100, 0).size());
        assertEquals(1, issues.list(pid, null, null, "typos in docs", 100, 0).size());
        assertEquals(0, issues.list(pid, null, null, "zzz", 100, 0).size());
    }

    @Test
    void listPaging() {
        long pid = newProject();
        for (int i = 0; i < 5; i++) issues.create(pid, "issue " + i, "", "low");
        assertEquals(2, issues.list(pid, null, null, null, 2, 0).size());
        assertEquals(2, issues.list(pid, null, null, null, 2, 2).size());
        assertEquals(1, issues.list(pid, null, null, null, 2, 4).size());
        assertEquals(0, issues.list(pid, null, null, null, 2, 5).size());
    }

    @Test
    void badFilterValuesAre400() {
        long pid = newProject();
        assertThrows(ServiceException.class, () -> issues.list(pid, "nope", null, null, 10, 0));
        assertThrows(ServiceException.class, () -> issues.list(pid, null, "nope", null, 10, 0));
        assertThrows(ServiceException.class, () -> issues.list(pid, null, null, null, 0, 0));
        assertThrows(ServiceException.class, () -> issues.list(pid, null, null, null, 101, 0));
        assertThrows(ServiceException.class, () -> issues.list(pid, null, null, null, 10, -1));
    }

    // ---------- comments ----------

    @Test
    void commentsAreAddedAndListed() {
        long pid = newProject();
        long id = issues.create(pid, "t", "", "low").id;
        comments.create(id, "first");
        comments.create(id, "second");
        assertEquals(2, comments.list(id).size());
        assertEquals("first", comments.list(id).get(0).body);
    }

    @Test
    void emptyCommentIs400() {
        long pid = newProject();
        long id = issues.create(pid, "t", "", "low").id;
        assertThrows(ServiceException.class, () -> comments.create(id, "  "));
    }

    @Test
    void commentingOnUnknownIssueIs404() {
        assertThrows(ServiceException.class, () -> comments.create(999, "hi"));
        assertThrows(ServiceException.class, () -> comments.list(999));
    }
}
