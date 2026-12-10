package tracker.service;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tracker.model.Issue;
import tracker.repository.Db;
import tracker.repository.IssueRepository;
import tracker.repository.ProjectRepository;
import tracker.model.Project;

import static org.junit.jupiter.api.Assertions.*;

class IssueServiceTest {
    private Db db;
    private IssueService svc;
    private Project project;

    @BeforeEach
    void setUp() throws Exception {
        db = new Db(null); // in-memory
        ProjectRepository pr = new ProjectRepository(db);
        IssueRepository ir = new IssueRepository(db);
        svc = new IssueService(ir, pr);
        project = pr.create("proj", System.currentTimeMillis());
    }

    private Issue create() {
        return svc.create(project.id, "t", "d", "high", 0);
    }

    @Test
    void titleIsRequired() {
        assertThrows(ServiceException.class, () -> svc.create(project.id, "  ", "", "low", 0));
        assertThrows(ServiceException.class, () -> svc.create(project.id, null, "", "low", 0));
    }

    @Test
    void invalidPriorityRejected() {
        assertThrows(ServiceException.class, () -> svc.create(project.id, "t", "", "urgent", 0));
    }

    @Test
    void defaultPriorityIsMedium() {
        Issue i = svc.create(project.id, "t", "", "", 0);
        assertEquals("medium", i.priority);
    }

    @Test
    void statusStartsOpen() {
        assertEquals("open", create().status);
    }

    @Test
    void allowedTransitions() {
        Issue i = create();
        assertEquals("in_progress", svc.changeStatus(i.id, "in_progress").status);
        assertEquals("done", svc.changeStatus(i.id, "done").status);
    }

    @Test
    void inProgressBackToOpen() {
        Issue i = create();
        svc.changeStatus(i.id, "in_progress");
        assertEquals("open", svc.changeStatus(i.id, "open").status);
    }

    @Test
    void doneIsTerminal() {
        Issue i = create();
        svc.changeStatus(i.id, "in_progress");
        svc.changeStatus(i.id, "done");
        assertThrows(ServiceException.class, () -> svc.changeStatus(i.id, "open"));
        assertThrows(ServiceException.class, () -> svc.changeStatus(i.id, "in_progress"));
    }

    @Test
    void openCannotJumpToDone() {
        Issue i = create();
        assertThrows(ServiceException.class, () -> svc.changeStatus(i.id, "done"));
    }

    @Test
    void sameStatusRejected() {
        Issue i = create();
        assertThrows(ServiceException.class, () -> svc.changeStatus(i.id, "open"));
    }

    @Test
    void invalidStatusValueRejected() {
        Issue i = create();
        assertThrows(ServiceException.class, () -> svc.changeStatus(i.id, "bogus"));
    }

    @Test
    void updateKeepsTitleRequired() {
        Issue i = create();
        assertThrows(ServiceException.class, () -> svc.update(i.id, "", "d", "low"));
    }

    @Test
    void deleteMissingIs404() {
        assertThrows(ServiceException.class, () -> svc.delete(99999));
    }

    @Test
    void createInMissingProjectIs404() {
        assertThrows(ServiceException.class, () -> svc.create(99999, "t", "", "low", 0));
    }
}
