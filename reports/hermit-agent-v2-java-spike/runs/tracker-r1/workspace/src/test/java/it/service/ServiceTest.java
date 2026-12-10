package it.service;

import it.model.Models.Issue;
import it.model.Models.Project;
import it.repository.Repository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.DriverManager;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Unit tests for the service business rules, against a fresh in-memory database. */
class ServiceTest {
    private Connection conn;
    private Service service;
    private Project project;

    @BeforeEach
    void setUp() throws Exception {
        conn = DriverManager.getConnection("jdbc:sqlite::memory:");
        Repository.createSchema(conn);
        service = new Service(new Repository(conn), () -> Instant.parse("2024-01-01T00:00:00Z"));
        project = service.createProject("P");
    }

    @AfterEach
    void tearDown() throws Exception {
        conn.close();
    }

    // ---------- status transitions ----------

    @Test
    void transitionTable() {
        assertTrue(Service.isAllowedTransition("open", "open"));
        assertTrue(Service.isAllowedTransition("open", "in_progress"));
        assertTrue(Service.isAllowedTransition("in_progress", "in_progress"));
        assertTrue(Service.isAllowedTransition("in_progress", "done"));
        assertTrue(Service.isAllowedTransition("in_progress", "open"));
        assertTrue(Service.isAllowedTransition("done", "done"));
        // rejected
        assertTrue(!Service.isAllowedTransition("open", "done"));
        assertTrue(!Service.isAllowedTransition("done", "open"));
        assertTrue(!Service.isAllowedTransition("done", "in_progress"));
    }

    @Test
    void happyPathMoves() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "high");
        assertEquals("open", i.status);
        assertEquals("in_progress", service.changeStatus(i.id, "in_progress").status);
        assertEquals("done", service.changeStatus(i.id, "done").status);
    }

    @Test
    void openToDoneRejected() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "high");
        Service.ServiceException e = assertThrows(Service.ServiceException.class,
                () -> service.changeStatus(i.id, "done"));
        assertEquals(409, e.status);
    }

    @Test
    void doneBackRejected() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "high");
        service.changeStatus(i.id, "in_progress");
        service.changeStatus(i.id, "done");
        assertEquals(409, assertThrows(Service.ServiceException.class,
                () -> service.changeStatus(i.id, "open")).status);
        assertEquals(409, assertThrows(Service.ServiceException.class,
                () -> service.changeStatus(i.id, "in_progress")).status);
    }

    @Test
    void inProgressBackToOpenAllowed() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "high");
        service.changeStatus(i.id, "in_progress");
        assertEquals("open", service.changeStatus(i.id, "open").status);
    }

    @Test
    void badStatusValueRejected() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "high");
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.changeStatus(i.id, "bogus")).status);
    }

    @Test
    void statusOnMissingIssue() throws Exception {
        assertEquals(404, assertThrows(Service.ServiceException.class,
                () -> service.changeStatus(999, "done")).status);
    }

    // ---------- title required ----------

    @Test
    void createIssueRequiresTitle() throws Exception {
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.createIssue(project.id, "  ", "d", "low")).status);
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.createIssue(project.id, null, "d", "low")).status);
    }

    @Test
    void updateIssueRequiresTitle() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "low");
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.updateIssue(i.id, "", "d", "low")).status);
    }

    @Test
    void priorityValidation() throws Exception {
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.createIssue(project.id, "t", "d", "urgent")).status);
        Issue i = service.createIssue(project.id, "t", "d", "low");
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.updateIssue(i.id, "t", "d", "nope")).status);
    }

    // ---------- project rules ----------

    @Test
    void duplicateProjectName() throws Exception {
        service.createProject("Dup");
        assertEquals(409, assertThrows(Service.ServiceException.class,
                () -> service.createProject("Dup")).status);
    }

    @Test
    void blankProjectName() throws Exception {
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.createProject("   ")).status);
    }

    @Test
    void renameCollision() throws Exception {
        service.createProject("A");
        service.createProject("B");
        long b = service.listProjects().stream().filter(p -> p.name.equals("B")).findFirst().get().id;
        assertEquals(409, assertThrows(Service.ServiceException.class,
                () -> service.renameProject(b, "A")).status);
    }

    @Test
    void deleteProjectWithOpenIssues() throws Exception {
        service.createIssue(project.id, "t", "d", "low");
        assertEquals(409, assertThrows(Service.ServiceException.class,
                () -> service.deleteProject(project.id)).status);
    }

    @Test
    void deleteProjectWithInProgressIssues() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "low");
        service.changeStatus(i.id, "in_progress");
        assertEquals(409, assertThrows(Service.ServiceException.class,
                () -> service.deleteProject(project.id)).status);
    }

    @Test
    void deleteProjectAllDone() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "low");
        service.changeStatus(i.id, "in_progress");
        service.changeStatus(i.id, "done");
        service.deleteProject(project.id); // no exception
        assertTrue(service.listProjects().isEmpty());
    }

    @Test
    void deleteProjectNoIssues() throws Exception {
        service.deleteProject(project.id); // no exception
        assertTrue(service.listProjects().isEmpty());
    }

    @Test
    void missingProject() throws Exception {
        assertEquals(404, assertThrows(Service.ServiceException.class,
                () -> service.getProject(999)).status);
        assertEquals(404, assertThrows(Service.ServiceException.class,
                () -> service.deleteProject(999)).status);
        assertEquals(404, assertThrows(Service.ServiceException.class,
                () -> service.createIssue(999, "t", "d", "low")).status);
    }

    // ---------- stats ----------

    @Test
    void statsCounts() throws Exception {
        Issue a = service.createIssue(project.id, "a", "", "low");
        Issue b = service.createIssue(project.id, "b", "", "low");
        service.changeStatus(a.id, "in_progress");
        service.changeStatus(b.id, "in_progress");
        service.changeStatus(b.id, "done");
        var stats = service.projectStats(project.id);
        assertEquals(0, stats.get("open"));
        assertEquals(1, stats.get("in_progress"));
        assertEquals(1, stats.get("done"));
    }

    // ---------- comments ----------

    @Test
    void commentRules() throws Exception {
        Issue i = service.createIssue(project.id, "t", "d", "low");
        assertEquals(400, assertThrows(Service.ServiceException.class,
                () -> service.addComment(i.id, "  ")).status);
        assertEquals(404, assertThrows(Service.ServiceException.class,
                () -> service.addComment(999, "x")).status);
        service.addComment(i.id, "hello");
        service.addComment(i.id, "world");
        assertEquals(2, service.listComments(i.id).size());
        assertEquals(404, assertThrows(Service.ServiceException.class,
                () -> service.listComments(999)).status);
    }
}
