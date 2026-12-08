package dev.maceroulette.network.domain;

import java.util.Objects;

/** Explicit machine-readable cleanup contract; no runtime cleanup is performed by this value. */
public record CleanupResult(Status status, String detail) {

    public enum Status {
        COMPLETE,
        FAILED,
        UNKNOWN
    }

    public CleanupResult {
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(detail, "detail");
    }

    public static CleanupResult complete(String detail) {
        return new CleanupResult(Status.COMPLETE, detail);
    }

    public static CleanupResult failed(String detail) {
        return new CleanupResult(Status.FAILED, detail);
    }

    public static CleanupResult unknown(String detail) {
        return new CleanupResult(Status.UNKNOWN, detail);
    }

    public boolean isComplete() {
        return status == Status.COMPLETE;
    }
}
