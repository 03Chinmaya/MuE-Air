package com.mue.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "home_cache")
data class HomeCacheEntity(
    @PrimaryKey val sectionId: String,
    val title: String,
    val type: String,
    val position: Int,
    val tracksJson: String,
    val fetchedAt: Long,
    val expiresAt: Long
)
