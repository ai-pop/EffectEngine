package ru.gardenxas.effectengine.data.expr;

/** Formula error carrying the JSON path so the admin knows which field to fix. */
public final class ExprException extends RuntimeException {

    private final String path;
    private final String reason;

    public ExprException(String path, String reason) {
        super((path == null || path.isEmpty() ? "" : path + ": ") + reason);
        this.path = path == null ? "" : path;
        this.reason = reason;
    }

    public String path() {
        return path;
    }

    public String reason() {
        return reason;
    }
}
