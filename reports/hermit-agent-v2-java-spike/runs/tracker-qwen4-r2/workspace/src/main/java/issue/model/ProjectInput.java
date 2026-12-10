package issue.model;

/**
 * Input for {@code POST /api/projects} and {@code PUT /api/projects/{id}} (rename).
 *
 * @param name new project name; must be non-blank and at most 200 characters
 */
public record ProjectInput(String name) {
}
