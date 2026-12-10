package it.model;

import java.time.Instant;

public final class Models {
    private Models() {}

    public static class Project {
        public long id;
        public String name;
        public Instant createdAt;
    }

    public static class Issue {
        public long id;
        public long projectId;
        public String title;
        public String description;
        public String priority; // low | medium | high
        public String status;   // open | in_progress | done
        public Instant createdAt;
        public Instant updatedAt;
    }

    public static class Comment {
        public long id;
        public long issueId;
        public String body;
        public Instant createdAt;
    }
}
