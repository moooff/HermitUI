package issuetracker.service;

import issuetracker.model.*;
import issuetracker.repository.*;
import org.junit.jupiter.api.*;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for the business rules in IssueService (temp SQLite database per test). */
class IssueServiceTest {

    static IssueService service;

    @BeforeEach
    void setUp() throws Exception {
        Database db = Database.temp();
        db.initSchema();
        service = new IssueService(new ProjectRepository(db), new IssueRepository(db), new CommentRepository(db));
    }

    // ---------- projects ----------

    @Test
    void createProject() {
        Project p = service.createProject("Alpha");
        assertEquals("Alpha", p.getName());
        assertTrue(p.getId() > 0);
        assertEquals(1, service.listProjects().size());
    }

    @Test
    void duplicateProjectNameRejected() {
        service.createProject("Alpha");
        AppException e = assertThrows(AppException.class, () -> service.createProject("Alpha"));
        assertEquals(AppException.Kind.CONFLICT, e.getKind());
    }

    @Test
    void blankProjectNameRejected() {
        assertThrows(AppException.class, () -> service.createProject("   "));
        assertEquals(AppException.Kind.BAD_REQUEST,
                assertThrows(AppException.class, () -> service.createProject(null)).getKind());
    }

    @Test
    void renameProject() {
        Project p = service.createProject("Alpha");
        Project renamed = service.renameProject(p.getId(), "Beta");
        assertEquals("Beta", renamed.getName());
        assertEquals("Beta", service.getProject(p.getId()).getName());
    }

    @Test
    void renameToExistingNameRejected() {
        Project a = service.createProject("Alpha");
        service.createProject("Beta");
        AppException e = assertThrows(AppException.class, () -> service.renameProject(a.getId(), "Beta"));
        assertEquals(AppException.Kind.CONFLICT, e.getKind());
    }

    @Test
    void renameMissingProject404() {
        AppException e = assertThrows(AppException.class, () -> service.renameProject(999, "X"));
        assertEquals(AppException.Kind.NOT_FOUND, e.getKind());
    }

    // ---------- project delete ----------

    @Test
    void deleteEmptyProject() {
        Project p = service.createProject("Alpha");
        service.deleteProject(p.getId());
        assertTrue(service.listProjects().isEmpty());
    }

    @Test
    void deleteProjectWithOpenIssuesRejected() {
        Project p = service.createProject("Alpha");
        service.createIssue(p.getId(), "todo", "", null);
        AppException e = assertThrows(AppException.class, () -> service.deleteProject(p.getId()));
        assertEquals(AppException.Kind.CONFLICT, e.getKind());
        assertTrue(e.getMessage().contains("not done"));
    }

    @Test
    void deleteProjectWithAllDoneAllowed() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "todo", "", null);
        service.changeStatus(i.getId(), "in_progress");
        service.changeStatus(i.getId(), "done");
        service.deleteProject(p.getId());
        assertTrue(service.listProjects().isEmpty());
    }

    // ---------- issue title ----------

    @Test
    void blankTitleRejected() {
        Project p = service.createProject("Alpha");
        AppException e = assertThrows(AppException.class,
                () -> service.createIssue(p.getId(), "  ", null, null));
        assertEquals(AppException.Kind.BAD_REQUEST, e.getKind());
        assertTrue(e.getMessage().toLowerCase().contains("title"));
    }

    @Test
    void updateWithBlankTitleRejected() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "ok", "", null);
        AppException e = assertThrows(AppException.class, () -> service.updateIssue(i.getId(), "", null, null));
        assertEquals(AppException.Kind.BAD_REQUEST, e.getKind());
    }

    // ---------- status transitions ----------

    @Test
    void allowedTransitions() {
        assertTrue(IssueService.isAllowedMove(Status.OPEN, Status.IN_PROGRESS));
        assertTrue(IssueService.isAllowedMove(Status.IN_PROGRESS, Status.DONE));
        assertTrue(IssueService.isAllowedMove(Status.IN_PROGRESS, Status.OPEN));
    }

    @Test
    void rejectedTransitions() {
        assertFalse(IssueService.isAllowedMove(Status.OPEN, Status.DONE));
        assertFalse(IssueService.isAllowedMove(Status.DONE, Status.OPEN));
        assertFalse(IssueService.isAllowedMove(Status.DONE, Status.IN_PROGRESS));
    }

    @Test
    void openToDoneRejected409() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "", null);
        AppException e = assertThrows(AppException.class, () -> service.changeStatus(i.getId(), "done"));
        assertEquals(AppException.Kind.CONFLICT, e.getKind());
        assertEquals("open", service.getIssue(i.getId()).getStatus().name().toLowerCase());
    }

    @Test
    void doneToAnythingRejected409() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "", null);
        service.changeStatus(i.getId(), "in_progress");
        service.changeStatus(i.getId(), "done");
        assertEquals(AppException.Kind.CONFLICT,
                assertThrows(AppException.class, () -> service.changeStatus(i.getId(), "open")).getKind());
        assertEquals(AppException.Kind.CONFLICT,
                assertThrows(AppException.class, () -> service.changeStatus(i.getId(), "in_progress")).getKind());
    }

    @Test
    void fullPathWorks() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "", null);
        assertEquals(Status.IN_PROGRESS, service.changeStatus(i.getId(), "in_progress").getStatus());
        assertEquals(Status.DONE, service.changeStatus(i.getId(), "done").getStatus());
        assertThrows(AppException.class, () -> service.changeStatus(i.getId(), "open")); // done is final
        assertEquals(Status.DONE, service.getIssue(i.getId()).getStatus());
    }

    @Test
    void unknownStatus400() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "", null);
        AppException e = assertThrows(AppException.class, () -> service.changeStatus(i.getId(), "closed"));
        assertEquals(AppException.Kind.BAD_REQUEST, e.getKind());
    }

    // ---------- issue basics ----------

    @Test
    void defaultPriorityMediumAndStatusOpen() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "d", null);
        assertEquals(Priority.MEDIUM, i.getPriority());
        assertEquals(Status.OPEN, i.getStatus());
    }

    @Test
    void unknownPriorityRejected() {
        Project p = service.createProject("Alpha");
        AppException e = assertThrows(AppException.class,
                () -> service.createIssue(p.getId(), "t", null, "urgent"));
        assertEquals(AppException.Kind.BAD_REQUEST, e.getKind());
    }

    @Test
    void missingIssue404() {
        assertEquals(AppException.Kind.NOT_FOUND,
                assertThrows(AppException.class, () -> service.getIssue(999)).getKind());
        assertEquals(AppException.Kind.NOT_FOUND,
                assertThrows(AppException.class, () -> service.changeStatus(999, "open")).getKind());
    }

    @Test
    void missingProject404() {
        assertEquals(AppException.Kind.NOT_FOUND,
                assertThrows(AppException.class, () -> service.createIssue(999, "t", null, null)).getKind());
        assertEquals(AppException.Kind.NOT_FOUND,
                assertThrows(AppException.class, () -> service.projectStats(999)).getKind());
    }

    @Test
    void deleteIssueWorks() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "", null);
        service.deleteIssue(i.getId());
        assertEquals(0, service.listIssues(p.getId(), null, null, null, null, null).size());
    }

    // ---------- filters ----------

    @Test
    void filtersAndSearch() {
        Project p = service.createProject("Alpha");
        Issue a = service.createIssue(p.getId(), "Login bug", "form crashes", "high");
        Issue b = service.createIssue(p.getId(), "Docs", "update readme", "low");
        service.changeStatus(a.getId(), "in_progress");

        assertEquals(2, service.listIssues(p.getId(), null, null, null, null, null).size());
        assertEquals(1, service.listIssues(p.getId(), Status.OPEN, null, null, null, null).size());
        assertEquals(1, service.listIssues(p.getId(), Status.IN_PROGRESS, null, null, null, null).size());
        assertEquals(1, service.listIssues(p.getId(), null, Priority.HIGH, null, null, null).size());
        assertEquals(1, service.listIssues(p.getId(), null, null, "crashes", null, null).size());
        assertEquals(1, service.listIssues(p.getId(), null, null, "readme", null, null).size());
        assertEquals(0, service.listIssues(p.getId(), null, null, "zzz", null, null).size());
        assertEquals(1, service.countIssues(p.getId(), null, null, "login"));
    }

    @Test
    void searchEscapesLikeWildcards() {
        Project p = service.createProject("Alpha");
        service.createIssue(p.getId(), "100% done", "", null);
        service.createIssue(p.getId(), "abc", "", null);
        assertEquals(1, service.listIssues(p.getId(), null, null, "%", null, null).size());
        assertEquals(1, service.listIssues(p.getId(), null, null, "100%", null, null).size());
    }

    @Test
    void paging() {
        Project p = service.createProject("Alpha");
        for (int i = 0; i < 5; i++) service.createIssue(p.getId(), "issue " + i, "", null);
        assertEquals(2, service.listIssues(p.getId(), null, null, null, 2, 0).size());
        assertEquals(5, service.countIssues(p.getId(), null, null, null));
        // newest first (ORDER BY id DESC)
        assertEquals("issue 4", service.listIssues(p.getId(), null, null, null, 1, 0).get(0).getTitle());
        assertEquals("issue 3", service.listIssues(p.getId(), null, null, null, 1, 1).get(0).getTitle());
        assertEquals(1, service.listIssues(p.getId(), null, null, null, 2, 4).size());
    }

    // ---------- stats ----------

    @Test
    void statsCountsPerStatus() {
        Project p = service.createProject("Alpha");
        Issue a = service.createIssue(p.getId(), "a", "", null);
        Issue b = service.createIssue(p.getId(), "b", "", null);
        Issue c = service.createIssue(p.getId(), "c", "", null);
        service.changeStatus(b.getId(), "in_progress");
        service.changeStatus(c.getId(), "in_progress");
        service.changeStatus(c.getId(), "done");

        var stats = service.projectStats(p.getId());
        @SuppressWarnings("unchecked")
        var counts = (java.util.Map<String, Object>) stats.get("counts");
        assertEquals(1, counts.get("open"));
        assertEquals(1, counts.get("in_progress"));
        assertEquals(1, counts.get("done"));
        assertEquals(3, counts.get("total"));
    }

    // ---------- comments ----------

    @Test
    void addAndListComments() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "", null);
        service.addComment(i.getId(), "ann", "first");
        service.addComment(i.getId(), null, "second");
        var comments = service.listComments(i.getId());
        assertEquals(2, comments.size());
        assertEquals("first", comments.get(0).getBody());
        assertEquals("ann", comments.get(0).getAuthor());
        assertEquals("", comments.get(1).getAuthor());
    }

    @Test
    void blankCommentBodyRejected() {
        Project p = service.createProject("Alpha");
        Issue i = service.createIssue(p.getId(), "t", "", null);
        AppException e = assertThrows(AppException.class, () -> service.addComment(i.getId(), "ann", "  "));
        assertEquals(AppException.Kind.BAD_REQUEST, e.getKind());
        assertEquals(0, service.listComments(i.getId()).size());
    }

    @Test
    void commentOnMissingIssue404() {
        assertEquals(AppException.Kind.NOT_FOUND,
                assertThrows(AppException.class, () -> service.addComment(999, "a", "b")).getKind());
    }
}
