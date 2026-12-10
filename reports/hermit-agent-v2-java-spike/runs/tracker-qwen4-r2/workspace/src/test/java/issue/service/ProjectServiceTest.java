package issue.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import issue.model.ApiError;
import issue.model.Comment;
import issue.model.IssueInput;
import issue.model.IssueUpdate;
import issue.model.Priority;
import issue.model.Project;
import issue.model.ProjectInput;
import issue.model.Status;

@DisplayName("Project rules")
class ProjectServiceTest {

    private TestHarness h;

    @BeforeEach
    void setUp() {
        h = new TestHarness();
    }

    @AfterEach
    void tearDown() {
        h.close();
    }

    @Test
    void createsAndListsProjects() {
        Project a = h.projects.create(new ProjectInput("Platform"));
        Project b = h.projects.create(new ProjectInput("Website"));
        assertEquals(1, a.id());
        assertEquals(2, b.id());
        assertEquals("Platform", a.name());
        assertEquals(0, a.issueCount());
        List<Project> all = h.projects.list();
        assertEquals(2, all.size());
        assertEquals("Website", all.get(1).name());
        assertEquals(1, h.projects.get(a.id()).id());
    }

    @Test
    void rejectsBlankNames() {
        assertApiError(400, () -> h.projects.create(new ProjectInput("   ")));
        assertApiError(400, () -> h.projects.create(new ProjectInput(null)));
    }

    @Test
    void rejectsDuplicateNames() {
        h.projects.create(new ProjectInput("Platform"));
        ApiError e = assertApiError(409, () -> h.projects.create(new ProjectInput("platform")));
        assertTrue(e.getMessage().toLowerCase().contains("already exists"), e.getMessage());
    }

    @Test
    void renamesProjects() {
        long id = h.newProject("Platform");
        Project renamed = h.projects.rename(id, new ProjectInput("Platform 2"));
        assertEquals("Platform 2", renamed.name());
        assertEquals("Platform 2", h.projects.get(id).name());
    }

    @Test
    void renameRejectsBlankAndDuplicate() {
        h.newProject("Platform");
        long id = h.newProject("Website");
        assertApiError(400, () -> h.projects.rename(id, new ProjectInput(" ")));
        assertApiError(409, () -> h.projects.rename(id, new ProjectInput("platform")));
        assertEquals("Website", h.projects.get(id).name());
    }

    @Test
    void deletesOnlyFinishedProjects() {
        long empty = h.newProject("Empty");
        h.projects.delete(empty);
        assertThrows(ApiError.class, () -> h.projects.get(empty));

        long busy = h.newProject("Busy");
        h.issues.create(busy, new IssueInput("A", null, null, null));
        h.issues.create(busy, new IssueInput("B", null, null, null));
        ApiError e = assertApiError(409, () -> h.projects.delete(busy));
        assertTrue(e.getMessage().contains("2"), e.getMessage());

        // finish only one of the two: the project stays locked while issue B is still open
        long first = h.issues.list(busy, new issue.model.IssueQuery(null, null, null, 10, 0)).items().get(0).id();
        h.issues.changeStatus(first, "in_progress");
        h.issues.changeStatus(first, "done");
        assertApiError(409, () -> h.projects.delete(busy));

        long second = h.issues.list(busy, new issue.model.IssueQuery(null, null, null, 10, 0)).items().get(0).id();
        h.issues.changeStatus(second, "in_progress");
        h.issues.changeStatus(second, "done");
        h.projects.delete(busy);
        assertThrows(ApiError.class, () -> h.projects.get(busy));
    }

    @Test
    void deletingRemovesIssuesAndComments() {
        long pid = h.newProject("Platform");
        long iid = h.issues.create(pid, new IssueInput("A", null, null, null)).id();
        h.issues.addComment(iid, "note", "ana");
        h.issues.changeStatus(iid, "in_progress");
        h.issues.changeStatus(iid, "done");
        h.projects.delete(pid);
        // the project is gone: reading it (or its issues) reports 404, nothing is left behind
        assertThrows(ApiError.class, () -> h.issues.list(pid, new issue.model.IssueQuery(null, null, null, 10, 0)));
        assertThrows(ApiError.class, () -> h.issues.get(iid));
        assertThrows(ApiError.class, () -> h.comments.get(1));
    }

    @Test
    void statsCountIssuesPerStatus() {
        long pid = h.newProject("Platform");
        long a = h.issues.create(pid, new IssueInput("A", null, null, null)).id();
        long b = h.issues.create(pid, new IssueInput("B", null, null, null)).id();
        long c = h.issues.create(pid, new IssueInput("C", null, null, null)).id();
        h.issues.changeStatus(b, "in_progress");
        h.issues.changeStatus(c, "in_progress");
        h.issues.changeStatus(c, "done");

        var stats = h.projects.stats(pid).toMap();
        assertEquals(1, stats.get("open"));
        assertEquals(1, stats.get("in_progress"));
        assertEquals(1, stats.get("done"));
        assertEquals(3, stats.get("total"));
    }

    @Test
    void unknownProjectIsNotFound() {
        assertApiError(404, () -> h.projects.get(999));
        assertApiError(404, () -> h.projects.rename(999, new ProjectInput("x")));
        assertApiError(404, () -> h.projects.delete(999));
        assertApiError(404, () -> h.projects.stats(999));
    }

    private static ApiError assertApiError(int status, Runnable run) {
        ApiError e = assertThrows(ApiError.class, run::run);
        assertEquals(status, e.status(), "expected status " + status + " but was " + e.status() + ": " + e.getMessage());
        return e;
    }
}
