package tracker.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tracker.model.Issue;
import tracker.repository.Db;
import tracker.repository.IssueRepository;
import tracker.repository.ProjectRepository;
import tracker.model.Project;

import static org.junit.jupiter.api.Assertions.*;

class ProjectServiceTest {
    private Db db;
    private ProjectService svc;
    private IssueService issues;

    @BeforeEach
    void setUp() throws Exception {
        db = new Db(null);
        ProjectRepository pr = new ProjectRepository(db);
        IssueRepository ir = new IssueRepository(db);
        issues = new IssueService(ir, pr);
        svc = new ProjectService(pr);
    }

    @Test
    void createAndList() {
        Project p = svc.create("alpha", 0);
        assertEquals("alpha", p.name);
        assertTrue(svc.list().size() >= 1);
    }

    @Test
    void nameRequired() {
        assertThrows(ServiceException.class, () -> svc.create("  ", 0));
    }

    @Test
    void duplicateNameRejected() {
        svc.create("alpha", 0);
        assertThrows(ServiceException.class, () -> svc.create("alpha", 0));
    }

    @Test
    void renameToExistingNameRejected() {
        Project a = svc.create("a", 0);
        Project b = svc.create("b", 0);
        assertThrows(ServiceException.class, () -> svc.rename(b.id, "a"));
    }

    @Test
    void renameToSelfNameAllowed() {
        Project a = svc.create("a", 0);
        assertEquals("a", svc.rename(a.id, "a").name);
    }

    @Test
    void renameWorks() {
        Project a = svc.create("a", 0);
        assertEquals("a2", svc.rename(a.id, "a2").name);
    }

    @Test
    void deleteWithOpenIssuesRejected() {
        Project p = svc.create("p", 0);
        issues.create(p.id, "i", "", "low", 0);
        assertThrows(ServiceException.class, () -> svc.delete(p.id));
    }

    @Test
    void deleteWithInProgressIssuesRejected() {
        Project p = svc.create("p", 0);
        Issue i = issues.create(p.id, "i", "", "low", 0);
        issues.changeStatus(i.id, "in_progress");
        assertThrows(ServiceException.class, () -> svc.delete(p.id));
    }

    @Test
    void deleteWithOnlyDoneIssuesAllowed() {
        Project p = svc.create("p", 0);
        Issue i = issues.create(p.id, "i", "", "low", 0);
        issues.changeStatus(i.id, "in_progress");
        issues.changeStatus(i.id, "done");
        assertDoesNotThrow(() -> svc.delete(p.id));
    }

    @Test
    void deleteEmptyProjectAllowed() {
        Project p = svc.create("p", 0);
        assertDoesNotThrow(() -> svc.delete(p.id));
    }

    @Test
    void getMissingIs404() {
        assertThrows(ServiceException.class, () -> svc.get(99999));
    }
}
