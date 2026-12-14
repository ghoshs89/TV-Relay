package dev.relay.tv.companion

/** Capabilities of each local phone page. Credential entry happens in Relay itself. */
enum class CompanionScope {
    FULL,
    JOIN,
    SOURCES;

    fun allows(method: String, action: String): Boolean =
        (this != SOURCES && method == "GET" && action.isEmpty()) || (this == FULL && when (method) {
            "GET" -> action in setOf("backup.json", "backup.relay", "logs", "library", "api/library")
            "POST" -> action in setOf("restore", "api/library", "sources-remove")
            else -> false
        })

    val pairs: Boolean get() = this != FULL
}
