package tracker.http;

import tracker.model.Comment;
import tracker.model.Issue;
import tracker.model.Page;
import tracker.model.Project;
import tracker.model.Stats;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The JSON shapes of the API. */
final class Views {
    private Views() { }

    static Map<String, Object> project(Project p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id());
        m.put("name", p.name());
        m.put("createdAt", p.createdAt());
        return m;
    }

    static Map<String, Object> issue(Issue i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.id());
        m.put("projectId", i.projectId());
        m.put("title", i.title());
        m.put("description", i.description());
        m.put("priority", i.priority().wire());
        m.put("status", i.status().wire());
        m.put("createdAt", i.createdAt());
        m.put("updatedAt", i.updatedAt());
        return m;
    }

    static Map<String, Object> comment(Comment c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id());
        m.put("issueId", c.issueId());
        m.put("body", c.body());
        m.put("createdAt", c.createdAt());
        return m;
    }

    static Map<String, Object> issues(Page<Issue> page) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("items", page.items().stream().map(Views::issue).toList());
        m.put("total", page.total());
        m.put("limit", page.limit());
        m.put("offset", page.offset());
        return m;
    }

    static Map<String, Object> stats(Stats s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("projectId", s.projectId());
        m.put("open", s.open());
        m.put("in_progress", s.inProgress());
        m.put("done", s.done());
        m.put("total", s.total());
        return m;
    }

    static List<Map<String, Object>> projects(List<Project> ps) { return ps.stream().map(Views::project).toList(); }

    static List<Map<String, Object>> comments(List<Comment> cs) { return cs.stream().map(Views::comment).toList(); }
}
