package it.model;

import java.util.LinkedHashMap;
import java.util.Map;

/** A project groups issues. */
public record Project(long id, String name, String createdAt) {

    public Map<String, Object> toMap() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("name", name);
        m.put("created_at", createdAt);
        return m;
    }
}
