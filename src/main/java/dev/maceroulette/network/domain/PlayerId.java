package dev.maceroulette.network.domain;

import java.util.Objects;
import java.util.UUID;

/** Stable player identity used by the domain; deliberately independent of server APIs. */
public record PlayerId(UUID value) {

    public PlayerId {
        Objects.requireNonNull(value, "value");
    }

    public static PlayerId of(UUID value) {
        return new PlayerId(value);
    }
}
