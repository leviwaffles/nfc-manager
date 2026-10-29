package com.nfcmanager.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

@Database(
    entities = [FolderEntity::class, CardEntity::class, TagEntity::class, CardTagRef::class, WriteLogEntity::class, ScanLogEntity::class, FormTemplateEntity::class],
    version = 3, exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun cards(): CardDao
    abstract fun folders(): FolderDao
    abstract fun tags(): TagDao
    abstract fun writeLog(): WriteLogDao
    abstract fun scanLog(): ScanLogDao
    abstract fun formTemplates(): FormTemplateDao

    companion object {
        /** v2 adds the scan log; existing cards, folders and tags are untouched. */
        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `scan_log` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `uid` TEXT NOT NULL, " +
                    "`cardType` TEXT NOT NULL, `summary` TEXT NOT NULL, `time` INTEGER NOT NULL, `rawJson` TEXT NOT NULL)")
            }
        }

        /** v3 adds saved Custom data forms. */
        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `form_templates` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, " +
                    "`json` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)")
            }
        }

        /** Builds the SQLCipher-encrypted database; the passphrase lives in the Android Keystore. */
        fun build(ctx: Context): AppDatabase {
            System.loadLibrary("sqlcipher")
            val factory = SupportOpenHelperFactory(DbKey.passphrase(ctx))
            return Room.databaseBuilder(ctx.applicationContext, AppDatabase::class.java, "nfc_cards.db")
                .openHelperFactory(factory).addMigrations(MIGRATION_1_2, MIGRATION_2_3).build()
        }
    }
}

/** Random DB passphrase, stored encrypted with a non-exportable AES key in the Android Keystore. */
object DbKey {
    private const val ALIAS = "nfc_db_key"

    fun passphrase(ctx: Context): ByteArray {
        val sp = ctx.getSharedPreferences("dbkey", Context.MODE_PRIVATE)
        val key = secretKey()
        val stored = sp.getString("p", null)
        if (stored != null) {
            val raw = Base64.decode(stored, Base64.NO_WRAP)
            val c = Cipher.getInstance("AES/GCM/NoPadding")
            c.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, raw.copyOfRange(0, 12)))
            return c.doFinal(raw.copyOfRange(12, raw.size))
        }
        val pass = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        val out = c.iv + c.doFinal(pass)
        sp.edit().putString("p", Base64.encodeToString(out, Base64.NO_WRAP)).apply()
        return pass
    }

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        kg.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build()
        )
        return kg.generateKey()
    }
}
