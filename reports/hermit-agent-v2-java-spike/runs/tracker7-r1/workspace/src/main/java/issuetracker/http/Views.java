package issuetracker.http;

import issuetracker.model.Comment;
import issuetracker.model.Issue;
import issuetracker.model.Project;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Serialises models to the JSON maps the API answers with. */
public final class Views {

    private Views() {}

    public static Map<String, Object> project(Project p) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", p.id);
        m.put("name", p.name);
        return m;
    }

    public static Map<String, Object> issue(Issue i) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", i.id);
        m.put("project_id", i.projectId);
        m.put("title", i.title);
        m.put("description", i.description);
        m.put("priority", i.priority);
        m.put("status", i.status);
        m.put("created_at", i.createdAt);
        return m;
    }

    public static List<Map<String, Object>> issues(List<Issue> list) {
        return list.stream().map(Views::issue).toList();
    }

    public static Map<String, Object> comment(Comment c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", c.id);
        m.put("issue_id", c.issueId);
        m.put("body", c.body);
        m.put("created_at", c.createdAt);
        return m;
    }

    public static List<Map<String, Object>> comments(List<Comment> list) {
        return list.stream().map(Views::comment).toList();
    }
}
