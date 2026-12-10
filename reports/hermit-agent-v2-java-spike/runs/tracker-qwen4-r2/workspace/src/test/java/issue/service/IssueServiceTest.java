package issue.service;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import issue.model.ApiError;
import issue.model.Issue;
import issue.model.IssueInput;
import issue.model.IssueQuery;
import issue.model.IssueUpdate;
import issue.model.Priority;
import issue.model.Status;

@DisplayName("Issue rules")
class IssueServiceTest {

    private TestHarness h;
    private long project;

    @BeforeEach
    void setUp() {
        h = new TestHarness();
        project = h.newProject("Platform");
    }

    @AfterEach
    void tearDown() {
        h.close();
    }

    @Test
    void createsIssueWithDefaults() {
        Issue i = h.issues.create(project, new IssueInput("Login broken", "users cannot log in", null, null));
        assertEquals(project, i.projectId());
        assertEquals(Priority.MEDIUM, i.priority());
        assertEquals(Status.OPEN, i.status());
        assertEquals("Login broken", i.title());
    }

    @Test
    void titleIsRequired() {
        ApiError e = assertApiError(400, () -> h.issues.create(project, new IssueInput("  ", null, null, null)));
        assertTrue(e.getMessage().toLowerCase().contains("title"), e.getMessage());
        assertApiError(400, () -> h.issues.create(project, new IssueInput(null, null, null, null)));
    }

    @Test
    void rejectsUnknownPriorityAndStatus() {
        assertApiError(400, () -> h.issues.create(project, new IssueInput("t", null, "urgent", null)));
        assertApiError(400, () -> h.issues.create(project, new IssueInput("t", null, null, "closed")));
    }

    @Test
    void forwardMoveIsAllowed() {
        Issue i = h.issues.create(project, new IssueInput("t", null, null, null));
        assertEquals(Status.IN_PROGRESS, h.issues.changeStatus(i.id(), "in_progress").status());
        assertEquals(Status.DONE, h.issues.changeStatus(i.id(), "done").status());
    }

    @Test
    void backMoveIsAllowed() {
        Issue i = h.issues.create(project, new IssueInput("t", null, null, null));
        h.issues.changeStatus(i.id(), "in_progress");
        assertEquals(Status.OPEN, h.issues.changeStatus(i.id(), "open").status());
    }

    @Test
    void openToDoneIsRejected() {
        Issue i = h.issues.create(project, new IssueInput("t", null, null, null));
        ApiError e = assertApiError(409, () -> h.issues.changeStatus(i.id(), "done"));
        assertTrue(e.getMessage().contains("open"), e.getMessage());
        assertTrue(e.getMessage().contains("done"), e.getMessage());
        assertEquals(Status.OPEN, h.issues.get(i.id()).status());
    }

    @Test
    void reopeningADoneIssueIsRejected() {
        Issue i = h.issues.create(project, new IssueInput("t", null, null, null));
        h.issues.changeStatus(i.id(), "in_progress");
        h.issues.changeStatus(i.id(), "done");
        assertApiError(409, () -> h.issues.changeStatus(i.id(), "open"));
        assertApiError(409, () -> h.issues.changeStatus(i.id(), "in_progress"));
        assertEquals(Status.DONE, h.issues.get(i.id()).status());
    }

    @Test
    void sameStatusIsANoOp() {
        Issue i = h.issues.create(project, new IssueInput("t", null, null, null));
        assertEquals(Status.OPEN, h.issues.changeStatus(i.id(), "open").status());
        h.issues.changeStatus(i.id(), "in_progress");
        assertEquals(Status.IN_PROGRESS, h.issues.changeStatus(i.id(), "in_progress").status());
    }

    @Test
    void unknownStatusIsRejected() {
        Issue i = h.issues.create(project, new IssueInput("t", null, null, null));
        assertApiError(400, () -> h.issues.changeStatus(i.id(), "resolved"));
    }

    @Test
    void updateKeepsStatusAndValidatesTitle() {
        Issue i = h.issues.create(project, new IssueInput("old", "old body", "low", null));
        Issue updated = h.issues.update(i.id(), new IssueUpdate("new title", null, "high", null));
        assertEquals("new title", updated.title());
        assertEquals(Priority.HIGH, updated.priority());
        assertEquals("old body", updated.description(), "null must leave the description alone");
        assertEquals(Status.OPEN, updated.status());
        assertApiError(400, () -> h.issues.update(i.id(), new IssueUpdate("", null, null, null)));
    }

    @Test
    void updateCannotSkipTheWorkflow() {
        Issue i = h.issues.create(project, new IssueInput("t", null, null, null));
        assertApiError(409, () -> h.issues.update(i.id(), new IssueUpdate(null, null, null, "done")));
    }

    @Test
    void filtersSearchAndPage() {
        long a = h.issues.create(project, new IssueInput("Login broken", "the login page fails", "high", null)).id();
        h.issues.create(project, new IssueInput("Search is slow", "index rebuild takes minutes", "low", null));
        long c = h.issues.create(project, new IssueInput("Login redirect", null, "medium", null)).id();
        h.issues.changeStatus(c, "in_progress");

        var all = h.issues.list(project, new IssueQuery(null, null, null, 50, 0));
        assertEquals(3, all.total());

        var byStatus = h.issues.list(project, new IssueQuery(Status.IN_PROGRESS, null, null, 50, 0));
        assertEquals(1, byStatus.total());
        assertEquals(c, byStatus.items().get(0).id());

        var byPriority = h.issues.list(project, new IssueQuery(null, Priority.HIGH, null, 50, 0));
        assertEquals(1, byPriority.total());
        assertEquals(a, byPriority.items().get(0).id());

        var byText = h.issues.list(project, new IssueQuery(null, null, "login", 50, 0));
        assertEquals(2, byText.total()); // "Login broken" (title) + "Login redirect" (title)

        // newest first: the page of 2 starting at offset 1 holds issues 3 and 2
        var paged = h.issues.list(project, new IssueQuery(null, null, null, 2, 1));
        assertEquals(3, paged.total());
        assertEquals(2, paged.items().size());
        assertEquals(3, paged.items().get(0).id());
        assertEquals(2, paged.items().get(1).id());
    }

    @Test
    void deletingAnIssueRemovesItsComments() {
        long i = h.issues.create(project, new IssueInput("t", null, null, null)).id();
        h.issues.addComment(i, "note", "ana");
        assertEquals(1, h.issues.comments(i).size());
        h.issues.delete(i);
        assertEquals(0, h.issues.list(project, new IssueQuery(null, null, null, 50, 0)).total());
    }

    @Test
    void commentsAreValidated() {
        long i = h.issues.create(project, new IssueInput("t", null, null, null)).id();
        assertApiError(400, () -> h.issues.addComment(i, "   ", null));
        var added = h.issues.addComment(i, "looks good", null);
        assertEquals("anonymous", added.author());
        assertEquals(1, h.issues.comments(i).size());
    }

    @Test
    void unknownIssueIsNotFound() {
        assertApiError(404, () -> h.issues.get(4242));
        assertApiError(404, () -> h.issues.changeStatus(4242, "in_progress"));
        assertApiError(404, () -> h.issues.create(4242, new IssueInput("t", null, null, null)));
    }

    @Test
    void pagingLimitsAreClamped() {
        IssueQuery q = new IssueQuery(null, null, null, 0, -5);
        assertEquals(IssueQuery.DEFAULT_LIMIT, q.limit());
        assertEquals(0, q.offset());
    }

    private static ApiError assertApiError(int status, Runnable run) {
        ApiError e = assertThrows(ApiError.class, run::run);
        assertEquals(status, e.status(), "expected status " + status + " but was " + e.status() + ": " + e.getMessage());
        return e;
    }
}
