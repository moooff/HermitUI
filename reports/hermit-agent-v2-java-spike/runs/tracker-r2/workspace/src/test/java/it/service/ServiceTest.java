package it.service;

import it.model.Issue;
import it.repository.Db;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Unit tests for the service business rules (fresh temp database per test). */
class ServiceTest {

    private Path dbFile;
    private Db db;
    private Service service;
    private long projectId;

    @BeforeEach
    void setUp() throws Exception {
        dbFile = Files.createTempFile("it-test", ".db");
        Files.deleteIfExists(dbFile);
        db = new Db(dbFile.toString());
        db.createSchema();
        service = new Service(db);
        projectId = service.createProject("test").id();
    }

    @AfterEach
    void tearDown() throws Exception {
        db.close();
        Files.deleteIfExists(dbFile);
    }

    private long newIssue() throws Exception {
        return service.createIssue(projectId, "issue", "desc", "medium").id();
    }

    // ---------- status transitions ----------

    @Test
    void openToInProgressIsAllowed() throws Exception {
        long id = newIssue();
        Issue i = service.changeStatus(id, "in_progress");
        assertEquals("in_progress", i.status());
    }

    @Test
    void inProgressToDoneIsAllowed() throws Exception {
        long id = newIssue();
        service.changeStatus(id, "in_progress");
        Issue i = service.changeStatus(id, "done");
        assertEquals("done", i.status());
    }

    @Test
    void inProgressBackToOpenIsAllowed() throws Exception {
        long id = newIssue();
        service.changeStatus(id, "in_progress");
        Issue i = service.changeStatus(id, "open");
        assertEquals("open", i.status());
    }

    @Test
    void openToDoneIsRejected() throws Exception {
        long id = newIssue();
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.changeStatus(id, "done"));
        assertEquals(409, e.status());
    }

    @Test
    void doneIsFinal() throws Exception {
        long id = newIssue();
        service.changeStatus(id, "in_progress");
        service.changeStatus(id, "done");
        for (String to : new String[]{"open", "in_progress"}) {
            ServiceException e = assertThrows(ServiceException.class,
                    () -> service.changeStatus(id, to));
            assertEquals(409, e.status());
        }
    }

    @Test
    void sameStatusIsRejected() throws Exception {
        long id = newIssue();
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.changeStatus(id, "open"));
        assertEquals(409, e.status());
    }

    @Test
    void unknownStatusIsRejected400() throws Exception {
        long id = newIssue();
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.changeStatus(id, "nope"));
        assertEquals(400, e.status());
    }

    @Test
    void isAllowedMoveTable() {
        assertTrue(Service.isAllowedMove("open", "in_progress"));
        assertTrue(Service.isAllowedMove("in_progress", "done"));
        assertTrue(Service.isAllowedMove("in_progress", "open"));
        assertFalse(Service.isAllowedMove("open", "done"));
        assertFalse(Service.isAllowedMove("done", "open"));
        assertFalse(Service.isAllowedMove("done", "in_progress"));
        assertFalse(Service.isAllowedMove("open", "open"));
    }

    // ---------- validation ----------

    @Test
    void missingTitleIsRejected400() throws Exception {
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.createIssue(projectId, "  ", "d", "low"));
        assertEquals(400, e.status());
    }

    @Test
    void badPriorityIsRejected400() throws Exception {
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.createIssue(projectId, "t", "d", "urgent"));
        assertEquals(400, e.status());
    }

    @Test
    void issueOnMissingProjectIs404() throws Exception {
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.createIssue(9999, "t", "d", "low"));
        assertEquals(404, e.status());
    }

    // ---------- projects ----------

    @Test
    void duplicateProjectNameIs409() throws Exception {
        service.createProject("alpha");
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.createProject("alpha"));
        assertEquals(409, e.status());
    }

    @Test
    void renameToTakenNameIs409() throws Exception {
        service.createProject("alpha");
        long b = service.createProject("beta").id();
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.renameProject(b, "alpha"));
        assertEquals(409, e.status());
    }

    @Test
    void renameToOwnNameIsFine() throws Exception {
        service.renameProject(projectId, "test");
    }

    @Test
    void deleteProjectWithOpenIssuesIs409() throws Exception {
        newIssue(); // stays open
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.deleteProject(projectId));
        assertEquals(409, e.status());
    }

    @Test
    void deleteProjectWithOnlyDoneIssuesIsAllowed() throws Exception {
        long id = newIssue();
        service.changeStatus(id, "in_progress");
        service.changeStatus(id, "done");
        service.deleteProject(projectId);
        assertTrue(db.projectById(projectId).isEmpty());
    }

    @Test
    void deleteMissingProjectIs404() throws Exception {
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.deleteProject(9999));
        assertEquals(404, e.status());
    }

    // ---------- comments ----------

    @Test
    void emptyCommentIs400() throws Exception {
        long id = newIssue();
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.addComment(id, "  "));
        assertEquals(400, e.status());
    }

    @Test
    void commentOnMissingIssueIs404() throws Exception {
        ServiceException e = assertThrows(ServiceException.class,
                () -> service.addComment(9999, "hi"));
        assertEquals(404, e.status());
    }

    @Test
    void commentsRoundTrip() throws Exception {
        long id = newIssue();
        service.addComment(id, "first");
        service.addComment(id, "second");
        assertEquals(2, service.listComments(id).size());
    }

    // ---------- stats ----------

    @Test
    void statsCountPerStatus() throws Exception {
        long a = newIssue();
        service.changeStatus(a, "in_progress");
        long b = newIssue();
        long c = newIssue();
        service.changeStatus(c, "in_progress");
        service.changeStatus(c, "done");
        var stats = service.projectStats(projectId);
        assertEquals(1, stats.get("open"));
        assertEquals(1, stats.get("in_progress"));
        assertEquals(1, stats.get("done"));
    }
}
