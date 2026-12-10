package tracker.model;

public record Issue(long id, long projectId, String title, String description,
                    Priority priority, Status status, String createdAt, String updatedAt) {}
