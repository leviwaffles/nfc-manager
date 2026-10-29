package com.nfcmanager.export

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.documentfile.provider.DocumentFile
import com.nfcmanager.data.CardEntity
import com.nfcmanager.data.Snapshot
import com.nfcmanager.data.CardTagRef
import com.nfcmanager.data.FolderEntity
import com.nfcmanager.data.TagEntity
import com.nfcmanager.nfc.CardData
import com.nfcmanager.util.hexOrNull
import com.nfcmanager.util.sanitizeFileName
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

enum class ExportFormat(val label: String, val ext: String) {
    JSON("JSON", ".json"), FLIPPER("Flipper .nfc", ".nfc"), BIN("Raw .bin", ".bin")
}

data class ExportItem(val path: List<String>, val name: String, val card: CardData)

object Exporters {
    fun render(name: String, card: CardData, f: ExportFormat): ByteArray = when (f) {
        ExportFormat.JSON -> JSONObject().put("name", name).put("card", card.toJson()).toString(2).toByteArray()
        ExportFormat.FLIPPER -> flipper(card).toByteArray()
        ExportFormat.BIN -> bin(card)
    }

    fun flipper(c: CardData): String {
        val sb = StringBuilder("Filetype: Flipper NFC device\nVersion: 4\n")
        val uid = c.uid.chunked(2).joinToString(" ")
        fun sp(h: String) = h.chunked(2).joinToString(" ")
        when {
            c.isClassic -> {
                sb.append("# Nfc device type can be UID, Mifare Ultralight, Mifare Classic\nDevice type: Mifare Classic\n")
                sb.append("UID: $uid\nATQA: ${sp(c.atqa)}\nSAK: ${sp(c.sak)}\n")
                val n = c.sectors.sumOf { it.blocks.size }
                val type = when (n) { 20 -> "MINI"; 128 -> "2K"; 256 -> "4K"; else -> "1K" }
                sb.append("Mifare Classic type: $type\nData format version: 2\n# Mifare Classic blocks, '??' means unknown data\n")
                var b = 0
                for (s in c.sectors) for (blk in s.blocks) {
                    sb.append("Block $b: ").append(if (blk.length == 32) sp(blk) else List(16) { "??" }.joinToString(" ")).append('\n'); b++
                }
            }
            c.isUltralight -> {
                sb.append("# Nfc device type can be UID, Mifare Ultralight, Mifare Classic\nDevice type: ${c.cardType}\n")
                sb.append("UID: $uid\nATQA: ${sp(c.atqa)}\nSAK: ${sp(c.sak)}\n")
                sb.append("Pages total: ${c.pages.size}\nPages read: ${c.pages.size}\n")
                c.pages.forEachIndexed { i, p -> sb.append("Page $i: ${sp(p)}\n") }
            }
            else -> sb.append("Device type: UID\nUID: $uid\nATQA: ${sp(c.atqa)}\nSAK: ${sp(c.sak)}\n")
        }
        return sb.toString()
    }

    fun bin(c: CardData): ByteArray = when {
        c.isClassic -> ByteArrayOutputStream().also { o -> c.sectors.forEach { s -> s.blocks.forEach { o.write(if (it.length == 32) it.hexOrNull()!! else ByteArray(16)) } } }.toByteArray()
        c.isUltralight -> ByteArrayOutputStream().also { o -> c.pages.forEach { o.write(it.hexOrNull() ?: ByteArray(4)) } }.toByteArray()
        c.ndefRaw.isNotEmpty() -> c.ndefBytes()
        else -> c.uid.hexOrNull() ?: ByteArray(0)
    }

    private fun fileName(i: ExportItem, f: ExportFormat, used: MutableSet<String>): String {
        val base = sanitizeFileName(i.name) + "_" + i.card.uid.takeLast(6)
        var n = base + f.ext; var k = 2
        val key = (i.path + n).joinToString("/")
        var full = key
        while (!used.add(full)) { n = "${base}_$k${f.ext}"; full = (i.path + n).joinToString("/"); k++ }
        return n
    }

    fun combinedJson(items: List<ExportItem>): ByteArray {
        val a = JSONArray()
        items.forEach { a.put(JSONObject().put("name", it.name).put("folder", it.path.joinToString("/")).put("card", it.card.toJson())) }
        return JSONObject().put("app", "NfcCardManager").put("version", 1).put("cards", a).toString(2).toByteArray()
    }

    /** Zip of one file per card (folder structure preserved). */
    fun zip(items: List<ExportItem>, f: ExportFormat): ByteArray {
        val out = ByteArrayOutputStream(); val used = HashSet<String>()
        ZipOutputStream(out).use { z ->
            items.forEach { i ->
                val name = fileName(i, f, used)
                z.putNextEntry(ZipEntry((i.path + name).joinToString("/")))
                z.write(render(i.name, i.card, f)); z.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** Writes into a device folder picked with the Storage Access Framework. Returns number of files written. */
    fun writeToTree(ctx: Context, tree: Uri, items: List<ExportItem>, f: ExportFormat, combined: Boolean): Int {
        val root = DocumentFile.fromTreeUri(ctx, tree) ?: return 0
        fun put(dir: DocumentFile, name: String, data: ByteArray): Boolean {
            val file = dir.createFile("application/octet-stream", name) ?: return false
            ctx.contentResolver.openOutputStream(file.uri)?.use { it.write(data) } ?: return false
            return true
        }
        if (combined) return if (put(root, "nfc_cards_export.json", combinedJson(items))) 1 else 0
        val used = HashSet<String>(); var n = 0
        items.forEach { i ->
            var dir: DocumentFile = root
            i.path.forEach { seg -> dir = dir.findFile(seg)?.takeIf { it.isDirectory } ?: dir.createDirectory(seg) ?: dir }
            if (put(dir, fileName(i, f, used), render(i.name, i.card, f))) n++
        }
        return n
    }

    fun share(ctx: Context, data: ByteArray, fileName: String, mime: String) {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val file = File(dir, fileName).also { it.writeBytes(data) }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(send, "Share").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // ---------------- backup / restore ----------------
    fun backup(s: Snapshot): ByteArray {
        val o = JSONObject().put("app", "NfcCardManager").put("version", 1)
        o.put("folders", JSONArray().also { a -> s.folders.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("parentId", it.parentId ?: JSONObject.NULL).put("color", it.color).put("icon", it.icon).put("createdAt", it.createdAt)) } })
        o.put("tags", JSONArray().also { a -> s.tags.forEach { a.put(JSONObject().put("id", it.id).put("name", it.name).put("color", it.color)) } })
        o.put("refs", JSONArray().also { a -> s.refs.forEach { a.put(JSONObject().put("c", it.cardId).put("t", it.tagId)) } })
        o.put("cards", JSONArray().also { a -> s.cards.forEach { c ->
            a.put(JSONObject().put("id", c.id).put("name", c.name).put("uid", c.uid).put("folderId", c.folderId ?: JSONObject.NULL)
                .put("icon", c.icon).put("color", c.color).put("notes", c.notes).put("favorite", c.favorite).put("cardType", c.cardType)
                .put("techs", c.techs).put("searchText", c.searchText).put("rawJson", c.rawJson).put("emulatable", c.emulatable)
                .put("sizeBytes", c.sizeBytes).put("scannedAt", c.scannedAt).put("lastEmulatedAt", c.lastEmulatedAt)
                .put("lastUsedAt", c.lastUsedAt).put("deletedAt", c.deletedAt ?: JSONObject.NULL))
        } })
        return o.toString().toByteArray()
    }

    fun parseBackup(bytes: ByteArray): Snapshot {
        val o = JSONObject(String(bytes, Charsets.UTF_8))
        require(o.optString("app") == "NfcCardManager") { "Not an NFC Card Manager backup" }
        fun nl(j: JSONObject, k: String): Long? = if (j.isNull(k)) null else j.getLong(k)
        val f = o.getJSONArray("folders"); val t = o.getJSONArray("tags"); val r = o.getJSONArray("refs"); val c = o.getJSONArray("cards")
        return Snapshot(
            List(f.length()) { f.getJSONObject(it).let { j -> FolderEntity(j.getLong("id"), j.getString("name"), nl(j, "parentId"), j.getInt("color"), j.getString("icon"), j.getLong("createdAt")) } },
            List(c.length()) { c.getJSONObject(it).let { j -> CardEntity(j.getLong("id"), j.getString("name"), j.getString("uid"), nl(j, "folderId"), j.getString("icon"), j.getInt("color"), j.getString("notes"), j.getBoolean("favorite"), j.getString("cardType"), j.getString("techs"), j.getString("searchText"), j.getString("rawJson"), j.getBoolean("emulatable"), j.getInt("sizeBytes"), j.getLong("scannedAt"), j.getLong("lastEmulatedAt"), j.getLong("lastUsedAt"), nl(j, "deletedAt")) } },
            List(t.length()) { t.getJSONObject(it).let { j -> TagEntity(j.getLong("id"), j.getString("name"), j.getInt("color")) } },
            List(r.length()) { r.getJSONObject(it).let { j -> CardTagRef(j.getLong("c"), j.getLong("t")) } }
        )
    }
}
