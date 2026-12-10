package issue.model;

/**
 * Input for {@code POST /api/issues/{id}/comments}.
 *
 * @param body   required, non-blank, at most 5000 characters
 * @param author display name, defaults to "anonymous"
 */
public record CommentInput(String body, String author) {
}
