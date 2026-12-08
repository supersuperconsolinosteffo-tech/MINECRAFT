# Control-plane frame envelope (initial codec)

This document describes the pure-Java frame codec introduced with the domain foundation. It is **not** a completed network control plane and must not be enabled in production by itself.

## Wire envelope

Each stream record has a four-byte network-order length prefix, then a bounded body of at most 16 KiB:

| Field | Encoding |
| --- | --- |
| Magic / version | `MRN1`, version 1 |
| Sender | 1-byte length plus 1–64 ASCII `[A-Za-z0-9._-]` bytes |
| Sequence | positive signed 64-bit, strictly increasing per sender |
| Issued / expiry | epoch-millisecond signed 64-bit values |
| Request ID | UUID, 128 bits |
| Payload | 2-byte unsigned length, maximum 12 KiB |
| Authentication | 32-byte HMAC-SHA-256 over all preceding envelope bytes |

The key must contain at least 32 bytes and is provided by deployment configuration; no secret belongs in source, YAML examples, CI logs, or command-line arguments. HMAC authenticates and detects modification but does not encrypt. The envelope rejects unknown versions, invalid lengths, expired frames, timestamps more than two seconds in the future, lifetimes longer than 30 seconds, invalid senders, weak keys, invalid MACs, and replay/out-of-order sequence numbers.

## Mandatory production work still outstanding

- Implement and pin a private authenticated transport (prefer mutually authenticated TLS), key rotation and peer-to-server allowlists. Never bind an unauthenticated public control listener; never silently fall back to plugin messaging.
- Persist sequence high-water marks atomically and fsync before acknowledging a frame. `ReplayGuard` is currently in-memory; callers must load its snapshot safely, and cannot claim restart-safe replay protection until persistence is implemented and crash-tested.
- Define a versioned typed payload schema, strict command allowlist, authorization by sender role, request-id deduplication, idempotent reservation state transitions, and durable response/outbox handling.
- Send the backend reservation decision before any proxy transfer; proxy sends only a target that the backend authorized. Keep reservations out of admitted counts. Acknowledge distinct stages: reservation, proxy connect result, actual arrival, safe waiting-area teleport, and backend membership commit.
- Bound concurrent connections, request rates, pending reservations and timeouts. Revalidate tokens, online state, readiness and instance generation on the server main thread before world/player mutation. Marshal all Bukkit API work to the main thread.
- Test forged source, bad MAC, replay across restart, duplicate request, expired request, truncation, oversized frames, slow readers, peer disconnect at every transfer stage, process restart, clock skew and key rotation.

The codec is intentionally independent of Bukkit and Velocity so it can be tested with the server-independent suite. No transport, listener, Velocity plugin, Citizens bridge, reservation-to-transfer flow, or durable replay store is implemented by this file.
