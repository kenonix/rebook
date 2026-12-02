package com.rebook.app.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "folder_settings")
data class FolderSettingsEntity(
    @PrimaryKey val folderPath: String,
    val pageTurnDirection: String // "LTR" or "RTL"
)
