package tracker.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tracker.model.ApiException;
import tracker.model.Issue;
import tracker.model.Project;
import tracker.repository.CommentRepository;
import tracker.repository.Db;
import tracker.repository.IssueRepository;
import tracker.repository.ProjectRepository;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class ServiceRulesTest {

    private Db db;
    private ProjectService projects;
    private IssueService issues;
    private CommentService comments;
    private Project project;

    @BeforeEach
    void setUp() throws Exception {
        db = new Db(":memory:");
        projects = new ProjectService(new ProjectRepository(db));
        issues = new IssueService(new IssueRepository(db), projects);
        comments = new CommentService(new CommentRepository(db), issues);
        project = projects.create("Alpha");
    }

    // ---- project rules ----

    @Test
    void createProjectRequiresName() {
        assertThrows(ApiException.class, () -> projects.create("   "));
        assertThrows(ApiException.class, () -> projects.create(null));
        ApiException e = assertThrows(ApiException.class, () -> projects.create(""));
        assertEquals(400, e.status());
    }

    @Test
    void duplicateProjectNameIs409() {
        projects.create("Beta");
        ApiException e = assertThrows(ApiException.class, () -> projects.create("Beta"));
        assertEquals(409, e.status());
    }

    @Test
    void renameToExistingNameIs409() {
        projects.create("Gamma");
        ApiException e = assertThrows(ApiException.class, () -> projects.rename(project.id(), "Gamma"));
        assertEquals(409, e.status());
    }

    @Test
    void renameToSameNameIsAllowed() {
        Project p = projects.rename(project.id(), "Alpha");
        assertEquals("Alpha", p.name());
    }

    @Test
    void deleteProjectWithOpenIssuesIs409() {
        issues.create(project.id(), "Still open", "", "low");
        ApiException e = assertThrows(ApiException.class, () -> projects.delete(project.id()));
        assertEquals(409, e.status());
    }

    @Test
    void deleteProjectWithInProgressIssuesIs409() {
        Issue i = issues.create(project.id(), "Work", "", "low");
        issues.changeStatus(i.id(), "in_progress");
        assertThrows(ApiException.class, () -> projects.delete(project.id()));
    }

    @Test
    void deleteProjectWithOnlyDoneIssuesIsAllowed() {
        Issue i = issues.create(project.id(), "Work", "", "low");
        issues.changeStatus(i.id(), "in_progress");
        issues.changeStatus(i.id(), "done");
        projects.delete(project.id());
        assertThrows(ApiException.class, () -> projects.get(project.id()));
    }

    @Test
    void deleteMissingProjectIs404() {
        ApiException e = assertThrows(ApiException.class, () -> projects.delete(999));
        assertEquals(404, e.status());
    }

    // ---- issue rules ----

    @Test
    void createIssueRequiresTitle() {
        ApiException e = assertThrows(ApiException.class, () -> issues.create(project.id(), "  ", "", "low"));
        assertEquals(400, e.status());
        assertThrows(ApiException.class, () -> issues.create(project.id(), null, "", "low"));
    }

    @Test
    void createIssueRejectsBadPriority() {
        ApiException e = assertThrows(ApiException.class, () -> issues.create(project.id(), "T", "", "urgent"));
        assertEquals(400, e.status());
    }

    @Test
    void newIssueStartsOpen() {
        Issue i = issues.create(project.id(), "T", "d", "high");
        assertEquals("open", i.status());
        assertEquals("high", i.priority());
    }

    @Test
    void legalTransitions() {
        Issue i = issues.create(project.id(), "T", "", "low");
        assertEquals("in_progress", issues.changeStatus(i.id(), "in_progress").status());
        assertEquals("open", issues.changeStatus(i.id(), "open").status());
        issues.changeStatus(i.id(), "in_progress");
        assertEquals("done", issues.changeStatus(i.id(), "done").status());
    }

    @Test
    void openToDoneIs409() {
        Issue i = issues.create(project.id(), "T", "", "low");
        ApiException e = assertThrows(ApiException.class, () -> issues.changeStatus(i.id(), "done"));
        assertEquals(409, e.status());
    }

    @Test
    void doneIsTerminal() {
        Issue i = issues.create(project.id(), "T", "", "low");
        issues.changeStatus(i.id(), "in_progress");
        issues.changeStatus(i.id(), "done");
        assertEquals(409, assertThrows(ApiException.class, () -> issues.changeStatus(i.id(), "open")).status());
        assertEquals(409, assertThrows(ApiException.class, () -> issues.changeStatus(i.id(), "in_progress")).status());
    }

    @Test
    void badStatusValueIs400() {
        Issue i = issues.create(project.id(), "T", "", "low");
        ApiException e = assertThrows(ApiException.class, () -> issues.changeStatus(i.id(), "blocked"));
        assertEquals(400, e.status());
    }

    @Test
    void updateRequiresTitle() {
        Issue i = issues.create(project.id(), "T", "", "low");
        ApiException e = assertThrows(ApiException.class, () -> issues.update(i.id(), "", "d", "low"));
        assertEquals(400, e.status());
    }

    @Test
    void getMissingIssueIs404() {
        ApiException e = assertThrows(ApiException.class, () -> issues.get(999));
        assertEquals(404, e.status());
    }

    // ---- filters & stats ----

    @Test
    void statsCountPerStatus() {
        Issue a = issues.create(project.id(), "A", "", "low");
        Issue b = issues.create(project.id(), "B", "", "high");
        issues.changeStatus(a.id(), "in_progress");
        issues.changeStatus(b.id(), "in_progress");
        issues.changeStatus(b.id(), "done");
        Map<String, Long> s = issues.stats(project.id());
        assertEquals(0L, s.get("open"));
        assertEquals(1L, s.get("in_progress"));
        assertEquals(1L, s.get("done"));
    }

    @Test
    void listFiltersByStatusAndPriority() {
        issues.create(project.id(), "Low one", "", "low");
        issues.create(project.id(), "High one", "", "high");
        assertEquals(1, issues.list(project.id(), "open", "low", null, 50, 0).size());
        assertEquals(1, issues.list(project.id(), null, "high", null, 50, 0).size());
        assertEquals(2, issues.list(project.id(), null, null, null, 50, 0).size());
    }

    @Test
    void listSearchMatchesTitleAndDescription() {
        issues.create(project.id(), "Login bug", "user cannot log in", "low");
        issues.create(project.id(), "Logout bug", "session not cleared", "low");
        assertEquals(1, issues.list(project.id(), null, null, "log in", 50, 0).size());
        assertEquals(2, issues.list(project.id(), null, null, "bug", 50, 0).size());
        assertEquals(0, issues.list(project.id(), null, null, "zzz", 50, 0).size());
    }

    @Test
    void listPagingWorks() {
        for (int n = 1; n <= 5; n++) issues.create(project.id(), "Issue " + n, "", "low");
        assertEquals(2, issues.list(project.id(), null, null, null, 2, 0).size());
        assertEquals(2, issues.list(project.id(), null, null, null, 2, 2).size());
        assertEquals(1, issues.list(project.id(), null, null, null, 2, 4).size());
        assertEquals(0, issues.list(project.id(), null, null, null, 2, 10).size());
    }

    @Test
    void badFilterValuesAre400() {
        assertThrows(ApiException.class, () -> issues.list(project.id(), "bogus", null, null, 50, 0));
        assertThrows(ApiException.class, () -> issues.list(project.id(), null, "bogus", null, 50, 0));
        assertThrows(ApiException.class, () -> issues.list(project.id(), null, null, null, 0, 0));
        assertThrows(ApiException.class, () -> issues.list(project.id(), null, null, null, 50, -1));
    }

    // ---- comments ----

    @Test
    void commentRequiresBody() {
        Issue i = issues.create(project.id(), "T", "", "low");
        ApiException e = assertThrows(ApiException.class, () -> comments.add(i.id(), "  "));
        assertEquals(400, e.status());
    }

    @Test
    void commentsListInOrder() {
        Issue i = issues.create(project.id(), "T", "", "low");
        comments.add(i.id(), "first");
        comments.add(i.id(), "second");
        assertEquals(2, comments.list(i.id()).size());
        assertEquals("first", comments.list(i.id()).get(0).body());
    }

    @Test
    void commentOnMissingIssueIs404() {
        ApiException e = assertThrows(ApiException.class, () -> comments.add(999, "hi"));
        assertEquals(404, e.status());
    }
}
