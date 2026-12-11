package dev.maceroulette.network.domain;

/** Explicit policy for whether allocation may create a new logical match. */
public enum CreationPolicy {
    EXISTING_ONLY,
    CREATE_IF_NEEDED
}
