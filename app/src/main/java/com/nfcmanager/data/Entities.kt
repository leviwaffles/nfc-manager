package com.nfcmanager.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

object Defaults { val COLOR: Int = 0xFF3F6B54.toInt() }

@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val parentId: Long? = null,
    val color: Int = Defaults.COLOR,
    val icon: String = "folder",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "cards", indices = [Index("folderId"), Index("uid")])
data class CardEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val uid: String,
    val folderId: Long? = null,
    val icon: String = "card",
    val color: Int = Defaults.COLOR,
    val notes: String = "",
    val favorite: Boolean = false,
    val cardType: String,
    val techs: String,
    val searchText: String,          // decoded NDEF content, lower-case
    val rawJson: String,             // full CardData dump
    val emulatable: Boolean,
    val sizeBytes: Int,
    val scannedAt: Long,
    val lastEmulatedAt: Long = 0,
    val lastUsedAt: Long = 0,
    val deletedAt: Long? = null      // soft delete (trash), purged after 30 days
)

/** Lightweight projection (no rawJson) used for lists. */
data class CardRow(
    val id: Long, val name: String, val uid: String, val folderId: Long?, val icon: String, val color: Int,
    val notes: String, val favorite: Boolean, val cardType: String, val techs: String, val searchText: String,
    val emulatable: Boolean, val sizeBytes: Int, val scannedAt: Long, val lastEmulatedAt: Long,
    val lastUsedAt: Long, val deletedAt: Long?
)

@Entity(tableName = "tags")
data class TagEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val color: Int = Defaults.COLOR
)

@Entity(tableName = "card_tags", primaryKeys = ["cardId", "tagId"], indices = [Index("tagId")])
data class CardTagRef(val cardId: Long, val tagId: Long)

/** Every successful read on the Scan screen, saved or not. rawJson is the full CardData dump. */
@Entity(tableName = "scan_log")
data class ScanLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val uid: String,
    val cardType: String,
    val summary: String,             // decoded NDEF, shortened
    val time: Long,
    val rawJson: String
)

/** A filled-in Custom data form saved for reuse. json is a list of {template, fields}. */
@Entity(tableName = "form_templates")
data class FormTemplateEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val json: String,
    val createdAt: Long
)

@Entity(tableName = "write_log")
data class WriteLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val cardName: String,
    val targetUid: String,
    val time: Long,
    val success: Boolean,
    val detail: String
)
