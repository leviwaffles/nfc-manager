@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.nfcmanager.ui.write

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nfcmanager.ui.*
import com.nfcmanager.writer.*
import java.io.File

/** Write > Custom data: a stack of records, each built from a template. */
@Composable
internal fun CustomDataSection(vm: WriteViewModel) {
    var appFinderFor by remember { mutableStateOf(-1) }
    var dialog by remember { mutableStateOf("") }
    var info by remember { mutableStateOf<String?>(null) }

    Text("Build the tag from one or more records. Put {n} anywhere for numbered batches.", style = MaterialTheme.typography.bodyMedium)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = { dialog = "card" }) { Text("Load a saved card") }
        TextButton(onClick = { dialog = "templates" }) { Text("Templates") }
        TextButton(onClick = { dialog = "save" }) { Text("Save as template") }
    }
    vm.formNote?.let { note ->
        SoftCard(Modifier.fillMaxWidth()) {
            Text(note, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { vm.formNote = null }, modifier = Modifier.align(Alignment.End)) { Text("OK") }
        }
    }
    vm.records.forEachIndexed { i, d ->
        key(i) { RecordEditor(vm, i, d, onFindApp = { appFinderFor = i }, onInfo = { info = it }) }
    }
    SecondaryButton("+ Add record") { vm.addRecord() }
    if (vm.records.size > 1) Text("A tap runs only Record 1. App launch records are the exception: they pick which app opens Record 1, from any position.",
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

    if (appFinderFor >= 0) AppFinderDialog(onDismiss = { appFinderFor = -1 }, onPick = { vm.setField(appFinderFor, "pkg", it); appFinderFor = -1 })
    info?.let { AlertDialog(onDismissRequest = { info = null }, title = { Text("Try it") }, text = { Text(it) }, confirmButton = { TextButton(onClick = { info = null }) { Text("OK") } }) }
    when (dialog) {
        "card" -> SavedCardPicker(onDismiss = { dialog = "" }, onPick = { vm.loadIntoForm(it); dialog = "" })
        "templates" -> FormTemplatesDialog(vm) { dialog = "" }
        "save" -> SaveTemplateDialog(vm) { dialog = "" }
    }
}

@Composable
private fun RecordEditor(vm: WriteViewModel, i: Int, d: RecordDraft, onFindApp: () -> Unit, onInfo: (String) -> Unit) {
    val ctx = LocalContext.current
    val many = vm.records.size > 1
    val pickContact = rememberLauncherForActivityResult(ActivityResultContracts.PickContact()) { uri ->
        if (uri != null) contactFields(ctx, uri)?.let { vm.setFields(i, it) } ?: Toast.makeText(ctx, "Couldn't read that contact.", Toast.LENGTH_SHORT).show()
    }
    val askContacts = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) pickContact.launch(null) else Toast.makeText(ctx, "Contacts access is needed to copy a contact's details.", Toast.LENGTH_LONG).show()
    }

    SoftCard(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (many) "Record ${i + 1}" + if (i == 0) " (acted on)" else "" else "Record", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            if (many) {
                IconButton(onClick = { vm.moveRecord(i, -1) }, enabled = i > 0) { Icon(Icons.Outlined.KeyboardArrowUp, "Move up") }
                IconButton(onClick = { vm.moveRecord(i, 1) }, enabled = i < vm.records.size - 1) { Icon(Icons.Outlined.KeyboardArrowDown, "Move down") }
                IconButton(onClick = { vm.removeRecord(i) }) { Icon(Icons.Outlined.Delete, "Remove record") }
            }
        }
        stackWarning(vm.records, i)?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(bottom = 8.dp)) }
        Picker("Template", d.template.label, TemplateType.values().toList(), { it.label }, { vm.setRecord(i, RecordDraft(it)) }, Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        val errors = NdefTemplates.errors(d.template, d.fields)
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            NdefTemplates.visibleFields(d.template, d.fields).forEach { f ->
                TemplateField(f, d.fields[f.key] ?: "", errors[f.key]) { vm.setField(i, f.key, it) }
            }
        }
        if (NdefTemplates.fields(d.template).any { it.required }) Text("* required", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

        // Helpers for filling the form.
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            if (NdefTemplates.fields(d.template).any { it.key == "pkg" }) TextButton(onClick = onFindApp) { Text("Find an app's package name") }
            if (d.template == TemplateType.VCARD) TextButton(onClick = {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED) pickContact.launch(null)
                else askContacts.launch(Manifest.permission.READ_CONTACTS)
            }) { Text("Fill from a contact") }
            if (d.template == TemplateType.GEO) TextButton(onClick = {
                val clip = (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString() ?: ""
                when (val r = parseMapsLocation(clip)) {
                    is MapsParse.Found -> vm.setFields(i, mapOf("lat" to r.lat, "lon" to r.lon) + (if (r.label.isNotEmpty()) mapOf("label" to r.label) else emptyMap()))
                    is MapsParse.Problem -> onInfo(r.message)
                }
            }) { Text("Paste a Maps link or coordinates") }
            TextButton(onClick = { tryRecord(ctx, d)?.let(onInfo) }) { Text("Try it") }
        }
        templateNote(d)?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
        val c = NdefTemplates.compat(d.template)
        Text("Android: ${c.android}.  iPhone: ${c.iphone}.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/**
 * Phones act on a tag's first record only (an app record is the exception: Android honours it anywhere).
 * Says so on every later record that won't run, with a better route where there is one.
 */
internal fun stackWarning(records: List<RecordDraft>, i: Int): String? {
    val d = records[i]
    if (i == 0 || d.template == TemplateType.APP) return null
    val first = records[0].template
    val tip = when {
        first == TemplateType.VCARD && d.template in setOf(TemplateType.LINK, TemplateType.PHONE, TemplateType.EMAIL, TemplateType.SOCIAL) ->
            " To include it, put it in the contact's own fields (Website, Phone, Email) instead."
        d.template == TemplateType.VCARD && first in setOf(TemplateType.LINK, TemplateType.SMART_POSTER) ->
            " To offer both, link to a web page with a \"Save contact\" button, or move the contact to Record 1."
        first == TemplateType.WIFI || d.template == TemplateType.WIFI -> " A tap can't join Wi-Fi and do something else; use a second tag for the other one."
        else -> " Move it up to make it the one that runs, or use a second tag."
    }
    return "Won't run on tap: phones only act on Record 1 (${first.label}). It's still stored on the tag, and NFC reader apps show it.$tip"
}

/** Extra explanation for the templates that need it. */
private fun templateNote(d: RecordDraft): String? = when (d.template) {
    TemplateType.LINK, TemplateType.MIME -> if ((d.fields["pkg"] ?: "").isBlank()) null
        else "With a package name, Android opens that app when the tag is tapped. If it isn't installed, Android opens its Play Store page, not the link."
    TemplateType.BLUETOOTH -> "Enter the device's MAC address (Settings > About on the other phone, or the device's label). Whether tapping starts pairing depends on the reading phone."
    TemplateType.MIRROR -> {
        val ok = NdefTemplates.missing(d.template, d.fields) == null && NdefTemplates.errors(d.template, d.fields).isEmpty()
        "Needs an NTAG213/215/216. The chip fills in its UID (14 hex characters) and/or a tap counter (6 hex characters) every time it's read, so a website can count taps or spot copies." +
            if (ok) "\nLink: " + NdefTemplates.mirrorUrl(d) else ""
    }
    TemplateType.REVIEW -> "Find your Place ID with Google's \"Place ID Finder\" page (search for it). The link opens your review form."
    TemplateType.SMART_POSTER -> "A link plus a title. Readers that support Smart Posters may show the title before opening the link."
    TemplateType.CALENDAR -> "Times use the reading phone's time zone. Leave Ends blank for one hour (or one day for a date)."
    TemplateType.SOCIAL, TemplateType.PAYMENT, TemplateType.WHATSAPP, TemplateType.DIRECTIONS ->
        NdefTemplates.records(d.template, d.fields)?.firstOrNull()?.toUri()?.let { "Link: $it" }
    else -> null
}

/** One form field of a template: keyboard and masking by kind, dropdown for choices, error under the field. */
@Composable
internal fun TemplateField(f: FieldSpec, value: String, error: String?, onChange: (String) -> Unit) {
    val label = if (f.required) "${f.label} *" else f.label
    if (f.kind == FieldKind.CHOICE) {
        val current = f.options.firstOrNull { it.first == value } ?: f.options.first()
        Picker(label, current.second, f.options, { it.second }, { onChange(it.first) }, Modifier.fillMaxWidth())
        return
    }
    var reveal by remember(f.key) { mutableStateOf(false) }
    val keyboard = when (f.kind) {
        FieldKind.URL -> KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrect = false)
        FieldKind.PHONE -> KeyboardOptions(keyboardType = KeyboardType.Phone)
        FieldKind.EMAIL -> KeyboardOptions(keyboardType = KeyboardType.Email, autoCorrect = false)
        FieldKind.PASSWORD -> KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrect = false)
        FieldKind.PACKAGE -> KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrect = false, capitalization = KeyboardCapitalization.None)
        else -> if (f.multiline) KeyboardOptions(capitalization = KeyboardCapitalization.Sentences) else KeyboardOptions.Default
    }
    OutlinedTextField(value, onChange, label = { Text(label) },
        placeholder = { if (f.hint.isNotEmpty()) Text(f.hint) }, singleLine = !f.multiline, minLines = if (f.multiline) 3 else 1,
        isError = error != null, supportingText = error?.let { { Text(it) } }, keyboardOptions = keyboard,
        visualTransformation = if (f.kind == FieldKind.PASSWORD && !reveal) PasswordVisualTransformation() else VisualTransformation.None,
        trailingIcon = if (f.kind == FieldKind.PASSWORD) { {
            IconButton(onClick = { reveal = !reveal }) {
                Icon(if (reveal) Icons.Outlined.VisibilityOff else Icons.Outlined.Visibility, if (reveal) "Hide password" else "Show password")
            }
        } } else null,
        modifier = Modifier.fillMaxWidth())
}

// ---- dialogs ----

@Composable
private fun FormTemplatesDialog(vm: WriteViewModel, onDismiss: () -> Unit) {
    val list by vm.formTemplates.collectAsStateWithLifecycle(initialValue = emptyList())
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Templates") },
        text = {
            if (list.isEmpty()) Text("No templates yet. Fill in the form and use \"Save as template\".")
            LazyColumn {
                items(list, key = { it.id }) { t ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { vm.loadFormTemplate(t.json, t.name); onDismiss() }, modifier = Modifier.weight(1f)) {
                            Text(t.name, modifier = Modifier.fillMaxWidth())
                        }
                        IconButton(onClick = { vm.deleteFormTemplate(t.id) }) { Icon(Icons.Outlined.Delete, "Delete ${t.name}") }
                    }
                }
            }
        }, confirmButton = {}, dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } })
}

@Composable
private fun SaveTemplateDialog(vm: WriteViewModel, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf(vm.records.first().template.label) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text("Save as template") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("Saves every record and what's typed in it, including passwords. Templates are kept in the app's encrypted database.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { vm.saveFormTemplate(name); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } })
}

// ---- contact picker ----

/** vCard fields from a picked contact. Needs READ_CONTACTS (asked for only when the button is used). */
private fun contactFields(ctx: Context, contact: Uri): Map<String, String>? = runCatching {
    val cr = ctx.contentResolver
    val id = cr.query(contact, arrayOf(ContactsContract.Contacts._ID), null, null, null)?.use { if (it.moveToFirst()) it.getLong(0) else null } ?: return null
    val out = HashMap<String, String>()
    val D = ContactsContract.Data.DATA1
    cr.query(ContactsContract.Data.CONTENT_URI,
        arrayOf(ContactsContract.Data.MIMETYPE, D, CommonDataKinds.StructuredName.GIVEN_NAME, CommonDataKinds.StructuredName.FAMILY_NAME, CommonDataKinds.Organization.TITLE),
        "${ContactsContract.Data.CONTACT_ID}=?", arrayOf(id.toString()), null)?.use { c ->
        while (c.moveToNext()) {
            val v = c.getString(1) ?: ""
            fun put(k: String, s: String?) { if (!s.isNullOrBlank() && out[k].isNullOrBlank()) out[k] = s.trim() }
            when (c.getString(0)) {
                CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE -> { put("first", c.getString(2)); put("last", c.getString(3)) }
                CommonDataKinds.Phone.CONTENT_ITEM_TYPE -> put("phone", v)
                CommonDataKinds.Email.CONTENT_ITEM_TYPE -> put("email", v)
                CommonDataKinds.Organization.CONTENT_ITEM_TYPE -> { put("org", v); put("title", c.getString(4)) }
                CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE -> put("address", v)
                CommonDataKinds.Website.CONTENT_ITEM_TYPE -> put("url", v)
                CommonDataKinds.Note.CONTENT_ITEM_TYPE -> put("note", v)
            }
        }
    }
    // Every vCard field is set, so details from a previously picked contact don't linger.
    listOf("first", "last", "org", "title", "phone", "email", "url", "address", "note").associateWith { out[it] ?: "" }
}.getOrNull()

// ---- Maps links ----

internal sealed class MapsParse {
    data class Found(val lat: String, val lon: String, val label: String) : MapsParse()
    data class Problem(val message: String) : MapsParse()
}

/** Coordinates from a full Google Maps link, a geo: URI, or plain "lat, lon". Short links need the internet, which this app doesn't use. */
internal fun parseMapsLocation(raw: String): MapsParse {
    val text = raw.trim()
    if (text.isEmpty()) return MapsParse.Problem("The clipboard is empty. Copy a Google Maps link or coordinates like 35.0844, -106.6504 first.")
    if (Regex("(maps\\.app\\.goo\\.gl|goo\\.gl/maps)").containsMatchIn(text))
        return MapsParse.Problem("That's a short Maps link. This app works offline, so it can't follow it. Open the link in a browser, then copy the full address from the address bar, or long-press the place in Maps and copy its coordinates.")
    val s = Uri.decode(text)
    val num = "(-?\\d{1,3}(?:\\.\\d+)?)"
    val patterns = listOf(
        Regex("!3d$num!4d$num"),                                      // the dropped pin
        Regex("[?&](?:q|ll|query|destination|center)=$num,\\s*$num"),
        Regex("@$num,$num"),                                            // map centre
        Regex("^geo:$num,$num"),
        Regex("^$num\\s*,\\s*$num$")
    )
    val m = patterns.firstNotNullOfOrNull { it.find(s) } ?: return MapsParse.Problem("No coordinates found in what's on the clipboard. Copy a full Google Maps link, or coordinates like 35.0844, -106.6504.")
    val lat = m.groupValues[1]; val lon = m.groupValues[2]
    if (lat.toDouble() !in -90.0..90.0 || lon.toDouble() !in -180.0..180.0) return MapsParse.Problem("Those coordinates are out of range.")
    val label = Regex("/place/([^/@?]+)").find(s)?.groupValues?.get(1)?.replace('+', ' ')?.replace("(", "")?.replace(")", "") ?: ""
    return MapsParse.Found(lat, lon, label)
}

// ---- Try it ----

/** Runs what a phone would do with this record. Returns a message instead when it can't (or shouldn't) be run here. */
private fun tryRecord(ctx: Context, d: RecordDraft): String? {
    NdefTemplates.missing(d.template, d.fields)?.let { return it }
    if (NdefTemplates.errors(d.template, d.fields).isNotEmpty()) return "Fix the highlighted fields first."
    fun f(k: String) = (d.fields[k] ?: "").trim()
    fun start(i: Intent): String? = try { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); null } catch (e: ActivityNotFoundException) { "No app on this phone handles that." }
    fun view(u: String) = start(Intent(Intent.ACTION_VIEW, Uri.parse(u)))
    fun file(name: String, type: String, bytes: ByteArray): String? {
        val dir = File(ctx.cacheDir, "exports").apply { mkdirs() }
        val out = File(dir, name).apply { writeBytes(bytes) }
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", out)
        return start(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
    val rec = NdefTemplates.records(d.template, d.fields)?.firstOrNull() ?: return "This record can't be built yet."
    return when (d.template) {
        TemplateType.MIRROR -> {
            val m = NdefTemplates.mirrorSpec(d)
            val sample = m.placeholder.replace("00000000000000", "04A1B2C3D4E5F6").replace("000000", "000001")
            view(NdefTemplates.mirrorUrl(d).replace(m.placeholder, sample))
        }
        TemplateType.PHONE -> start(Intent(Intent.ACTION_DIAL, rec.toUri()))
        TemplateType.SMS, TemplateType.EMAIL -> start(Intent(Intent.ACTION_SENDTO, rec.toUri()))
        TemplateType.VCARD -> file("try.vcf", "text/x-vcard", rec.payload)
        TemplateType.CALENDAR -> file("try.ics", "text/calendar", rec.payload)
        TemplateType.APP -> {
            val launch = ctx.packageManager.getLaunchIntentForPackage(f("pkg"))
            if (launch != null) start(launch) else view("https://play.google.com/store/apps/details?id=" + f("pkg"))
        }
        TemplateType.TEXT -> "A phone shows this text:\n\n" + f("text")
        TemplateType.WIFI -> "A phone offers to join \"${f("ssid")}\". This isn't run here because it would change this phone's Wi-Fi."
        TemplateType.BLUETOOTH -> "A phone offers to pair with ${f("name").ifEmpty { f("mac") }}. This isn't run here because it would start pairing."
        TemplateType.MIME -> "Only an app that handles ${f("mime")} reacts to this record, so there's nothing to open here."
        else -> rec.toUri()?.let { view(it.toString()) } ?: "There's nothing to open for this record."
    }
}
