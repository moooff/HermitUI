package issue.model;

import java.util.Map;

/**
 * Issue counts per status for one project.
 *
 * @param projectId  the project
 * @param open       number of issues in status open
 * @param inProgress number of issues in status in_progress
 * @param done       number of issues in status done
 * @param total      number of issues in the project (open + inProgress + done)
 */
public record ProjectStats(long projectId, int open, int inProgress, int done, int total) {

    /** Counts as returned by the API, so the JSON keeps the wire spelling of the statuses. */
    public Map<String, Object> toMap() {
        return Map.of(
                "project_id", projectId,
                "open", open,
                "in_progress", inProgress,
                "done", done,
                "total", total);
    }
}
