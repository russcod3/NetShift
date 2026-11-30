package edu.cs312.netshift.model

/** Values for `handoff_events.kind` (stored as TEXT, like the schema v1 enum-like columns). */
object HandoffKind {
    const val HANDOFF = "HANDOFF"
    const val DISCONNECT = "DISCONNECT"
    const val RECONNECT = "RECONNECT"
    const val NETWORK_CHANGE = "NETWORK_CHANGE"
    const val IP_CHANGE = "IP_CHANGE"
}

/** Values for `handoff_events.status`. RECOVERED is reserved for heartbeat-verified recovery (not implemented yet). */
object HandoffStatus {
    const val PENDING = "PENDING"
    const val UNVERIFIED = "UNVERIFIED"
    const val SUPERSEDED = "SUPERSEDED"
    const val SESSION_ENDED = "SESSION_ENDED"
}

/** Values for `handoff_events.timingQuality`. Callback timing only; no packet-level interruption is measured. */
object HandoffTimingQuality {
    const val CALLBACK_ONLY = "CALLBACK_ONLY"
}
