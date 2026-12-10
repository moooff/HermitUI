package it.model;

import java.util.LinkedHashMap;
import java.util.Map;

public record Comment(long id, long issueId, String body, String createdAt) {

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("issue_id", issueId);
        m.put("body", body);
        m.put("created_at", createdAt);
        return m;
    }
}
