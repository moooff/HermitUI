package it.model;

import java.util.LinkedHashMap;
import java.util.Map;

public record Issue(long id, long projectId, String title, String description,
                    String priority, String status, String createdAt) {

    public static final String PRIORITY_LOW = "low";
    public static final String PRIORITY_MEDIUM = "medium";
    public static final String PRIORITY_HIGH = "high";

    public static final String STATUS_OPEN = "open";
    public static final String STATUS_IN_PROGRESS = "in_progress";
    public static final String STATUS_DONE = "done";

    public static boolean isPriority(String p) {
        return PRIORITY_LOW.equals(p) || PRIORITY_MEDIUM.equals(p) || PRIORITY_HIGH.equals(p);
    }

    public static boolean isStatus(String s) {
        return STATUS_OPEN.equals(s) || STATUS_IN_PROGRESS.equals(s) || STATUS_DONE.equals(s);
    }

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("project_id", projectId);
        m.put("title", title);
        m.put("description", description);
        m.put("priority", priority);
        m.put("status", status);
        m.put("created_at", createdAt);
        return m;
    }
}
