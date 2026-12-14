package dev.relay.tv.data

/** Pure JVM cache tier budgets (artwork, metadata, discovery, temp) and auto-selection policy. */
enum class CacheTier(
    val id: String,
    val label: String,
    val artworkMb: Int,
    val metadataMb: Int,
    val discoveryMb: Int,
    val tempMb: Int,
) {
    LIGHTWEIGHT("lightweight", "Lightweight", 24, 8, 4, 4),
    BALANCED("balanced", "Balanced", 48, 16, 8, 8),
    HIGH("high", "High quality", 96, 32, 16, 16);

    val totalMb: Int get() = artworkMb + metadataMb + discoveryMb + tempMb
    val artworkBytes: Long get() = artworkMb * 1024L * 1024L
    val metadataBytes: Long get() = metadataMb * 1024L * 1024L
    val discoveryBytes: Long get() = discoveryMb * 1024L * 1024L
    val tempBytes: Long get() = tempMb * 1024L * 1024L

    companion object {
        fun of(id: String?): CacheTier? = entries.firstOrNull { it.id == id }

        fun resolve(setting: String, lowRam: Boolean, lowStorage: Boolean): CacheTier {
            of(setting)?.let { return it }
            return if (lowRam || lowStorage) LIGHTWEIGHT else BALANCED
        }
    }
}
