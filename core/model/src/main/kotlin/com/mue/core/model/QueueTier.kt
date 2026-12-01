package com.mue.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

const val MAX_QUEUE_SIZE = 100

sealed interface QueueTier {
    data class Context(val items: List<Track>, val origin: String) : QueueTier
    data class User(val items: List<Track>) : QueueTier
    data class Autoplay(val items: List<Track>) : QueueTier
}

data class TieredQueue(
    val context: QueueTier.Context = QueueTier.Context(emptyList(), "Queue"),
    val user: QueueTier.User = QueueTier.User(emptyList()),
    val autoplay: QueueTier.Autoplay = QueueTier.Autoplay(emptyList()),
    val currentTier: Tier = Tier.CONTEXT,
    val currentIndex: Int = 0
) {
    enum class Tier { CONTEXT, USER, AUTOPLAY }

    fun toFlatList(): List<Track> = context.items + user.items + autoplay.items
}

@Serializable
data class TieredQueueSnapshot(
    val contextItems: List<Track>,
    val userItems: List<Track>,
    val autoplayItems: List<Track>,
    val currentTier: String, // "CONTEXT" | "USER" | "AUTOPLAY"
    val currentIndex: Int,
    val savedAt: Long,
    val source: String = "Queue"
) {
    fun toTieredQueue(fallbackSource: String = "Restored"): TieredQueue {
        val parsedTier = parseTierOrNull(currentTier) ?: TieredQueue.Tier.CONTEXT
        val safeOrigin = source.ifBlank { fallbackSource }
        val cappedContext = contextItems.take(MAX_QUEUE_SIZE)
        val cappedUser = userItems.take(MAX_QUEUE_SIZE)
        val cappedAutoplay = autoplayItems.take(MAX_QUEUE_SIZE)
        val activeItems = when (parsedTier) {
            TieredQueue.Tier.CONTEXT -> cappedContext
            TieredQueue.Tier.USER -> cappedUser
            TieredQueue.Tier.AUTOPLAY -> cappedAutoplay
        }
        val safeIndex = if (activeItems.isNotEmpty()) currentIndex.coerceIn(0, activeItems.lastIndex) else 0
        return TieredQueue(
            context = QueueTier.Context(items = cappedContext, origin = safeOrigin),
            user = QueueTier.User(items = cappedUser),
            autoplay = QueueTier.Autoplay(items = cappedAutoplay),
            currentTier = parsedTier,
            currentIndex = safeIndex
        )
    }

    companion object {
        private val json = Json {
            ignoreUnknownKeys = true
            isLenient = true
            encodeDefaults = true
        }

        fun parseTierOrNull(raw: String?): TieredQueue.Tier? = when (raw?.uppercase()) {
            "CONTEXT" -> TieredQueue.Tier.CONTEXT
            "USER" -> TieredQueue.Tier.USER
            "AUTOPLAY" -> TieredQueue.Tier.AUTOPLAY
            else -> null
        }

        fun encode(snapshot: TieredQueueSnapshot): String = json.encodeToString(snapshot)

        fun decode(jsonStr: String): TieredQueueSnapshot? =
            runCatching { json.decodeFromString<TieredQueueSnapshot>(jsonStr) }.getOrNull()

        fun fromSnapshot(snapshot: TieredQueueSnapshot): TieredQueue = snapshot.toTieredQueue()
    }
}

fun TieredQueue.toSnapshot(savedAt: Long = System.currentTimeMillis()): TieredQueueSnapshot {
    val cappedContext = context.items.take(MAX_QUEUE_SIZE)
    val cappedUser = user.items.take(MAX_QUEUE_SIZE)
    val cappedAutoplay = autoplay.items.take(MAX_QUEUE_SIZE)
    val activeItems = when (currentTier) {
        TieredQueue.Tier.CONTEXT -> cappedContext
        TieredQueue.Tier.USER -> cappedUser
        TieredQueue.Tier.AUTOPLAY -> cappedAutoplay
    }
    val safeIndex = if (activeItems.isNotEmpty()) currentIndex.coerceIn(0, activeItems.lastIndex) else 0
    return TieredQueueSnapshot(
        contextItems = cappedContext,
        userItems = cappedUser,
        autoplayItems = cappedAutoplay,
        currentTier = currentTier.name,
        currentIndex = safeIndex,
        savedAt = savedAt,
        source = context.origin
    )
}
