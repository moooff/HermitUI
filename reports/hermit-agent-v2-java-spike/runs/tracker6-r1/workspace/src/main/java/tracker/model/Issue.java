package tracker.model;

public record Issue(
        long id,
        long projectId,
        String title,
        String description,
        String priority,
        String status,
        String createdAt
) {
}
