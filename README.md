# NFC Card Manager (Android)

Kotlin, Jetpack Compose, Material 3, Room (SQLCipher-encrypted), minSdk 26, targetSdk 37.
Scan, save, organize, inspect, write, emulate, import and export NFC cards. Only for cards you own or are authorized to use.

## Build
- **Command line:** `gradlew assembleRelease` with `JAVA_HOME` set to a JDK 17-21 (Gradle 9.8.2 can't run on JDK 25).
  The APK lands in `app/build/outputs/apk/release/`.
- **Android Studio:** File > Open > select this folder, let Gradle sync, then Run.
- Toolchain: Gradle 9.8.2, AGP 9.4.1 with built-in Kotlin 2.4.21, KSP 2.3.12, compile/target SDK 37. Versions live in `gradle/libs.versions.toml`.
- Signing: debug and release both use the key named in `~/.android/keys/NfcCardManager.properties` (kept out of the repo), so either build updates the installed app.
- Needs internet on first sync (Compose BOM, Room, SQLCipher `net.zetetic:sqlcipher-android`, biometric).
- Test on a real NFC phone (emulators have no NFC).

## Structure (`app/src/main/java/com/nfcmanager`)
| Package | What lives there |
|---|---|
| `nfc` | `TagReader` (all techs), `CardData` model (+JSON), NDEF decoder, access-bit decoder, `NfcHub` reader mode |
| `data` | Room entities/DAOs, encrypted `AppDatabase` + Keystore key, `Repository` (folders, tags, trash, write log) |
| `writer` | `CardWriter` (NDEF, NTAG/Ultralight, MIFARE Classic, magic Gen2, erase, password, read-only), NDEF templates |
| `emulation` | `EmulationService` (HCE: Type 4 NDEF tag + recorded ISO-DEP replay), `EmulationState` |
| `importers` | One parser per format (Flipper `.nfc`, `.mct`, Proxmark `.json`/`.eml`, NFC Tools/TagInfo JSON, raw `.bin/.dump`/hex, own JSON) |
| `export` | JSON / Flipper `.nfc` / raw `.bin` exporters, zip, SAF folder export, backup/restore, share sheet |
| `security` | Biometric / device-credential app lock |
| `ui` | Theme (cream `#FCFBF4`, black text, one forest-green accent), screens, navigation |

Font (in `res/font`): **IBM Plex Mono** everywhere: titles, body text and hex dumps (SIL OFL, license in `app/licenses`).

## Behaviour notes
- Bottom nav: Cards | Scan | Write | Emulate | Settings.
- Settings > NFC switches NFC on/off inside the app (Android doesn't let apps toggle the phone's NFC radio; the card-emulation service is disabled while off).
- Write > Custom data > App launch has a "Find an app's package name" picker listing installed apps.
- Settings > Appearance switches System / Light / Dark.
- Write > Custom data includes a Bluetooth connection template (NDEF Bluetooth OOB record: MAC address + optional name). Whether tapping it starts pairing depends on the reading phone.
- Scan and Write screens show the last tag the phone detected (UID + technologies) to help diagnose reads.
- Multi-select "Move" is the way to move cards between folders (no drag-and-drop gesture).
- HCE cannot emulate MIFARE Classic or a custom UID; such cards are labelled "Read/view only". ISO-DEP replay only answers recorded static SELECT responses.
- Many phones (Broadcom NFC chips) cannot talk to MIFARE Classic at all; the app detects this and says so.
- Gen1a magic cards need an external writer; the app explains this instead of failing generically.
- NFC Tools / TagInfo exports are not publicly specified, so that importer is best-effort.
- Locked pages, lock bits, sector trailers and block 0 are only written when you enable them behind warnings.
