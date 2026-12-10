package tracker.service;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tracker.model.Issue;
import tracker.model.Page;
import tracker.model.Priority;
import tracker.model.Project;
import tracker.model.Stats;
import tracker.model.Status;
import tracker.repository.Database;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TrackerServiceTest {
    @TempDir
    Path dir;
    Database db;
    TrackerService svc;
    Project p;

    @BeforeEach
    void setUp() {
        db = new Database(dir.resolve("test.db").toString());
        svc = new TrackerService(db, () -> "2026-12-09T10:00:00Z");
        p = svc.createProject("Alpha");
    }

    @AfterEach
    void tearDown() { db.close(); }

    /** An issue moved along the given statuses, each move allowed. */
    private Issue issueIn(Status status) {
        Issue i = svc.createIssue(p.id(), "Bug", null, null);
        if (status != Status.OPEN) i = svc.moveIssue(i.id(), "in_progress");
        if (status == Status.DONE) i = svc.moveIssue(i.id(), "done");
        return i;
    }

    @Nested
    class StatusMoves {
        @ParameterizedTest(name = "{0} -> {1} is allowed")
        @CsvSource({"OPEN,in_progress", "IN_PROGRESS,done", "IN_PROGRESS,open"})
        void allowed(Status from, String to) {
            Issue i = issueIn(from);
            assertEquals(to, svc.moveIssue(i.id(), to).status().wire());
            assertEquals(to, svc.getIssue(i.id()).status().wire());
        }

        @ParameterizedTest(name = "{0} -> {1} is a conflict")
        @CsvSource({"OPEN,done", "OPEN,open", "IN_PROGRESS,in_progress", "DONE,open", "DONE,in_progress", "DONE,done"})
        void forbidden(Status from, String to) {
            Issue i = issueIn(from);
            ConflictException e = assertThrows(ConflictException.class, () -> svc.moveIssue(i.id(), to));
            assertTrue(e.getMessage().contains("can't move from " + from.wire() + " to " + to), e.getMessage());
            assertEquals(from, svc.getIssue(i.id()).status(), "a refused move changes nothing");
        }

        @Test
        void unknownStatusIsInvalidNotConflict() {
            Issue i = issueIn(Status.OPEN);
            assertThrows(ValidationException.class, () -> svc.moveIssue(i.id(), "closed"));
            assertThrows(ValidationException.class, () -> svc.moveIssue(i.id(), ""));
            assertThrows(ValidationException.class, () -> svc.moveIssue(i.id(), null));
        }

        @Test
        void unknownIssue() {
            assertThrows(NotFoundException.class, () -> svc.moveIssue(999, "in_progress"));
        }

        @Test
        void transitionTableMatchesTheRules() {
            assertEquals(java.util.Set.of(Status.IN_PROGRESS), Status.OPEN.next());
            assertEquals(java.util.Set.of(Status.DONE, Status.OPEN), Status.IN_PROGRESS.next());
            assertTrue(Status.DONE.next().isEmpty());
        }
    }

    @Nested
    class Issues {
        @Test
        void titleIsRequired() {
            assertThrows(ValidationException.class, () -> svc.createIssue(p.id(), null, "x", "low"));
            assertThrows(ValidationException.class, () -> svc.createIssue(p.id(), "   ", "x", "low"));
            Issue i = svc.createIssue(p.id(), "Bug", "", "low");
            assertThrows(ValidationException.class, () -> svc.updateIssue(i.id(), "", null, null));
        }

        @Test
        void newIssueIsOpenWithMediumPriorityByDefault() {
            Issue i = svc.createIssue(p.id(), "  Bug  ", null, null);
            assertEquals("Bug", i.title());
            assertEquals("", i.description());
            assertEquals(Priority.MEDIUM, i.priority());
            assertEquals(Status.OPEN, i.status());
            assertEquals("2026-12-09T10:00:00Z", i.createdAt());
        }

        @Test
        void unknownPriorityIsInvalid() {
            assertThrows(ValidationException.class, () -> svc.createIssue(p.id(), "Bug", null, "urgent"));
        }

        @Test
        void issueNeedsAnExistingProject() {
            assertThrows(NotFoundException.class, () -> svc.createIssue(999, "Bug", null, null));
        }

        @Test
        void updateChangesOnlyGivenFields() {
            Issue i = svc.createIssue(p.id(), "Bug", "desc", "low");
            Issue u = svc.updateIssue(i.id(), null, null, "high");
            assertEquals("Bug", u.title());
            assertEquals("desc", u.description());
            assertEquals(Priority.HIGH, u.priority());
            assertEquals("", svc.updateIssue(i.id(), null, "", null).description());
        }

        @Test
        void filtersSearchAndPaging() {
            svc.createIssue(p.id(), "Login fails", "on Safari", "high");
            svc.createIssue(p.id(), "Write docs", "", "low");
            Issue css = svc.createIssue(p.id(), "Fix CSS", "button 100% wide", "medium");
            svc.moveIssue(css.id(), "in_progress");
            Project other = svc.createProject("Beta");
            svc.createIssue(other.id(), "Login on Beta", "", "high");

            assertEquals(3, svc.listIssues(p.id(), null, null, null, null, null).total());
            assertEquals(List.of("Fix CSS"), titles(svc.listIssues(p.id(), "in_progress", null, null, null, null)));
            assertEquals(List.of("Write docs"), titles(svc.listIssues(p.id(), null, "low", null, null, null)));
            assertEquals(List.of("Login fails"), titles(svc.listIssues(p.id(), null, null, "SAFARI", null, null)),
                    "search is case-insensitive and covers the description");
            assertEquals(List.of("Fix CSS"), titles(svc.listIssues(p.id(), null, null, "100%", null, null)),
                    "% in the search text is literal");
            assertEquals(0, svc.listIssues(p.id(), null, null, "_", null, null).total(), "_ is literal too");

            Page<Issue> page = svc.listIssues(p.id(), null, null, null, "2", "1");
            assertEquals(3, page.total());
            assertEquals(List.of("Fix CSS", "Write docs"), titles(page), "high priority first, then oldest");

            assertThrows(ValidationException.class, () -> svc.listIssues(p.id(), "closed", null, null, null, null));
            assertThrows(ValidationException.class, () -> svc.listIssues(p.id(), null, null, null, "0", null));
            assertThrows(ValidationException.class, () -> svc.listIssues(p.id(), null, null, null, "abc", null));
            assertThrows(ValidationException.class, () -> svc.listIssues(p.id(), null, null, null, null, "-1"));
            assertThrows(NotFoundException.class, () -> svc.listIssues(999, null, null, null, null, null));
        }

        private List<String> titles(Page<Issue> page) { return page.items().stream().map(Issue::title).toList(); }
    }

    @Nested
    class Projects {
        @Test
        void nameIsRequiredAndUnique() {
            assertThrows(ValidationException.class, () -> svc.createProject(" "));
            assertThrows(ConflictException.class, () -> svc.createProject("Alpha"));
            assertThrows(ConflictException.class, () -> svc.createProject(" Alpha "), "names are trimmed first");
        }

        @Test
        void rename() {
            Project b = svc.createProject("Beta");
            assertEquals("Gamma", svc.renameProject(b.id(), "Gamma").name());
            assertThrows(ConflictException.class, () -> svc.renameProject(b.id(), "Alpha"));
            assertEquals("Gamma", svc.renameProject(b.id(), "Gamma").name(), "keeping its own name is fine");
            assertThrows(NotFoundException.class, () -> svc.renameProject(999, "X"));
        }

        @Test
        void deleteIsRefusedWhileIssuesArentDone() {
            Issue open = issueIn(Status.OPEN);
            Issue busy = issueIn(Status.IN_PROGRESS);
            ConflictException e = assertThrows(ConflictException.class, () -> svc.deleteProject(p.id()));
            assertTrue(e.getMessage().contains("2 issues"), e.getMessage());

            svc.moveIssue(open.id(), "in_progress");
            svc.moveIssue(open.id(), "done");
            assertThrows(ConflictException.class, () -> svc.deleteProject(p.id()));
            svc.moveIssue(busy.id(), "done");
            svc.addComment(busy.id(), "shipped");

            svc.deleteProject(p.id());
            assertThrows(NotFoundException.class, () -> svc.getProject(p.id()));
            assertThrows(NotFoundException.class, () -> svc.getIssue(busy.id()), "done issues go with the project");
        }

        @Test
        void emptyProjectCanBeDeleted() {
            svc.deleteProject(p.id());
            assertTrue(svc.listProjects().isEmpty());
        }

        @Test
        void statsCountPerStatus() {
            issueIn(Status.OPEN);
            issueIn(Status.OPEN);
            issueIn(Status.IN_PROGRESS);
            issueIn(Status.DONE);
            Stats s = svc.stats(p.id());
            assertEquals(2, s.open());
            assertEquals(1, s.inProgress());
            assertEquals(1, s.done());
            assertEquals(4, s.total());
        }
    }

    @Nested
    class Comments {
        @Test
        void addAndList() {
            Issue i = issueIn(Status.OPEN);
            svc.addComment(i.id(), "first");
            svc.addComment(i.id(), "second");
            assertEquals(List.of("first", "second"), svc.listComments(i.id()).stream().map(c -> c.body()).toList());
        }

        @Test
        void bodyIsRequiredAndIssueMustExist() {
            Issue i = issueIn(Status.OPEN);
            assertThrows(ValidationException.class, () -> svc.addComment(i.id(), " "));
            assertThrows(NotFoundException.class, () -> svc.addComment(999, "hi"));
        }

        @Test
        void deletingAnIssueDeletesItsComments() {
            Issue i = issueIn(Status.OPEN);
            svc.addComment(i.id(), "bye");
            svc.deleteIssue(i.id());
            assertThrows(NotFoundException.class, () -> svc.listComments(i.id()));
        }
    }
}
