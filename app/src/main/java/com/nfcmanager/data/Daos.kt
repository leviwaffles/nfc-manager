package com.nfcmanager.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

private const val ROW_COLS = "id,name,uid,folderId,icon,color,notes,favorite,cardType,techs,searchText," +
    "emulatable,sizeBytes,scannedAt,lastEmulatedAt,lastUsedAt,deletedAt"

@Dao
interface CardDao {
    @Insert suspend fun insert(c: CardEntity): Long
    @Update suspend fun update(c: CardEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(list: List<CardEntity>)

    @Query("SELECT $ROW_COLS FROM cards WHERE deletedAt IS NULL") fun observeActive(): Flow<List<CardRow>>
    @Query("SELECT $ROW_COLS FROM cards WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC") fun observeTrash(): Flow<List<CardRow>>
    @Query("SELECT * FROM cards WHERE id=:id") suspend fun get(id: Long): CardEntity?
    @Query("SELECT * FROM cards WHERE id=:id") fun observe(id: Long): Flow<CardEntity?>
    @Query("SELECT * FROM cards WHERE uid=:uid AND deletedAt IS NULL") suspend fun byUid(uid: String): List<CardEntity>
    @Query("SELECT * FROM cards") suspend fun all(): List<CardEntity>
    @Query("SELECT * FROM cards WHERE id IN (:ids)") suspend fun getMany(ids: List<Long>): List<CardEntity>
    @Query("SELECT * FROM cards WHERE folderId IN (:folderIds) AND deletedAt IS NULL") suspend fun inFolders(folderIds: List<Long>): List<CardEntity>

    @Query("UPDATE cards SET deletedAt=:ts WHERE id IN (:ids)") suspend fun setDeleted(ids: List<Long>, ts: Long?)
    @Query("UPDATE cards SET folderId=:folderId WHERE id IN (:ids)") suspend fun move(ids: List<Long>, folderId: Long?)
    @Query("UPDATE cards SET folderId=NULL WHERE folderId IN (:folderIds)") suspend fun detach(folderIds: List<Long>)
    @Query("UPDATE cards SET favorite=:fav WHERE id IN (:ids)") suspend fun setFavorite(ids: List<Long>, fav: Boolean)
    @Query("UPDATE cards SET lastEmulatedAt=:ts, lastUsedAt=:ts WHERE id=:id") suspend fun touchEmulated(id: Long, ts: Long)
    @Query("UPDATE cards SET lastUsedAt=:ts WHERE id=:id") suspend fun touchUsed(id: Long, ts: Long)
    @Query("UPDATE cards SET notes=:notes WHERE id=:id") suspend fun setNotes(id: Long, notes: String)
    @Query("UPDATE cards SET name=:name, icon=:icon, color=:color WHERE id=:id") suspend fun setMeta(id: Long, name: String, icon: String, color: Int)
    @Query("SELECT id FROM cards WHERE deletedAt IS NOT NULL AND deletedAt < :before") suspend fun expiredIds(before: Long): List<Long>
    @Query("DELETE FROM cards WHERE id IN (:ids)") suspend fun deleteForever(ids: List<Long>)
    @Query("DELETE FROM cards") suspend fun clear()
}

@Dao
interface FolderDao {
    @Insert suspend fun insert(f: FolderEntity): Long
    @Update suspend fun update(f: FolderEntity)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAll(list: List<FolderEntity>)
    @Query("SELECT * FROM folders ORDER BY name COLLATE NOCASE") fun observeAll(): Flow<List<FolderEntity>>
    @Query("SELECT * FROM folders") suspend fun all(): List<FolderEntity>
    @Query("UPDATE folders SET parentId=:parentId WHERE id=:id") suspend fun move(id: Long, parentId: Long?)
    @Query("DELETE FROM folders WHERE id IN (:ids)") suspend fun deleteMany(ids: List<Long>)
    @Query("DELETE FROM folders") suspend fun clear()
}

@Dao
interface TagDao {
    @Insert suspend fun insert(t: TagEntity): Long
    @Update suspend fun update(t: TagEntity)
    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE") fun observeTags(): Flow<List<TagEntity>>
    @Query("SELECT * FROM card_tags") fun observeRefs(): Flow<List<CardTagRef>>
    @Query("SELECT * FROM tags") suspend fun allTags(): List<TagEntity>
    @Query("SELECT * FROM card_tags") suspend fun allRefs(): List<CardTagRef>
    @Query("SELECT tagId FROM card_tags WHERE cardId=:cardId") suspend fun tagIdsFor(cardId: Long): List<Long>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addRefs(refs: List<CardTagRef>)
    @Query("DELETE FROM card_tags WHERE cardId IN (:cardIds) AND tagId=:tagId") suspend fun removeRefs(cardIds: List<Long>, tagId: Long)
    @Query("DELETE FROM card_tags WHERE cardId IN (:cardIds)") suspend fun clearForCards(cardIds: List<Long>)
    @Query("DELETE FROM card_tags WHERE tagId=:tagId") suspend fun clearForTag(tagId: Long)
    @Query("DELETE FROM tags WHERE id=:id") suspend fun deleteTag(id: Long)
    @Query("DELETE FROM tags") suspend fun clearTags()
    @Query("DELETE FROM card_tags") suspend fun clearRefs()
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAllTags(list: List<TagEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAllRefs(list: List<CardTagRef>)
}

@Dao
interface ScanLogDao {
    @Insert suspend fun insert(e: ScanLogEntity)
    @Query("SELECT * FROM scan_log ORDER BY time DESC") fun observe(): Flow<List<ScanLogEntity>>
    @Query("SELECT * FROM scan_log WHERE id=:id") suspend fun get(id: Long): ScanLogEntity?
    @Query("DELETE FROM scan_log WHERE id NOT IN (SELECT id FROM scan_log ORDER BY time DESC LIMIT :keep)") suspend fun trim(keep: Int)
    @Query("DELETE FROM scan_log WHERE id=:id") suspend fun delete(id: Long)
    @Query("DELETE FROM scan_log") suspend fun clear()
}

@Dao
interface FormTemplateDao {
    @Insert suspend fun insert(e: FormTemplateEntity): Long
    @Query("SELECT * FROM form_templates ORDER BY name COLLATE NOCASE") fun observe(): Flow<List<FormTemplateEntity>>
    @Query("DELETE FROM form_templates WHERE id=:id") suspend fun delete(id: Long)
}

@Dao
interface WriteLogDao {
    @Insert suspend fun insert(e: WriteLogEntity)
    @Query("SELECT * FROM write_log ORDER BY time DESC") fun observe(): Flow<List<WriteLogEntity>>
    @Query("DELETE FROM write_log") suspend fun clear()
}
