package com.harold.tvremote

import android.content.Context
import org.json.JSONObject
import java.io.File

enum class ApplianceCategory(val label: String) {
    TV("TV"),
    AIR_CONDITIONER("Air conditioner"),
    FAN("Electric fan"),
    AUDIO("Audio / Soundbar"),
    SET_TOP_BOX("Set-top box"),
    PROJECTOR("Projector"),
    STREAMING("Streaming / Media"),
    DVD_BLURAY("DVD / Blu-Ray"),
    LED_LIGHTING("LED / Lighting")
}

enum class IrAction(val label: String) {
    POWER("Power"),
    UP("Up"),
    DOWN("Down"),
    LEFT("Left"),
    RIGHT("Right"),
    OK("OK"),
    BACK("Back"),
    HOME("Home"),
    MENU("Menu"),
    SOURCE("Source"),
    VOL_UP("Vol +"),
    VOL_DOWN("Vol -"),
    MUTE("Mute"),
    CH_UP("Ch +"),
    CH_DOWN("Ch -"),
    PLAY("Play"),
    PAUSE("Pause"),
    STOP("Stop"),
    PREV("Prev"),
    NEXT("Next"),
    EJECT("Eject"),
    REWIND("Rewind"),
    FAST_FORWARD("Fast forward"),
    DIGIT_0("0"),
    DIGIT_1("1"),
    DIGIT_2("2"),
    DIGIT_3("3"),
    DIGIT_4("4"),
    DIGIT_5("5"),
    DIGIT_6("6"),
    DIGIT_7("7"),
    DIGIT_8("8"),
    DIGIT_9("9"),
    INFO("Info"),

    // Air conditioner
    AC_POWER_TOGGLE("Power"),
    AC_TEMP_UP("Temp +"),
    AC_TEMP_DOWN("Temp -"),
    AC_MODE("Mode"),
    AC_FAN("Fan"),
    AC_SWING("Swing"),
    AC_TIMER("Timer"),

    // Electric fan
    FAN_POWER("Power"),
    FAN_SPEED("Speed"),
    FAN_OSCILLATE("Oscillate"),
    FAN_MODE("Mode"),
    FAN_TIMER("Timer"),

    // LED / Lighting
    BRIGHTNESS_UP("Bright +"),
    BRIGHTNESS_DOWN("Bright -"),
    LED_RED("Red"),
    LED_GREEN("Green"),
    LED_BLUE("Blue"),
    LED_WHITE("White"),
    LED_MODE("Mode")
}

data class IrProfile(
    val id: String,
    val brand: String,
    val category: ApplianceCategory,
    val description: String,
    val actions: Map<IrAction, IrFrameSpec>,
    val acProtocol: String? = null
) {
    val usesStatefulAc: Boolean
        get() = category == ApplianceCategory.AIR_CONDITIONER && acProtocol != null
}

/**
 * Native IR profile database backed by the bundled CC0-1.0 / public-spec JSON asset
 * (`app/src/main/assets/ir_database.json`), with lazy JVM test fallback and minimal static
 * emergency fallback if [init] has not been called yet.
 */
object IrDatabase {

    private const val ASSET_FILE_NAME = "ir_database.json"
    private const val FLIPPER_IRDB_DIR = "flipper_irdb"
    private const val FLIPPER_CATALOG_FILE = "flipper_irdb/catalog.json"
    private const val SUPPORTED_SCHEMA_VERSION = 1

    internal class LoadedDatabase(
        val profiles: List<IrProfile>,
        val byId: Map<String, IrProfile>,
        val byCategory: Map<ApplianceCategory, List<IrProfile>>,
        val brandGroupsById: Map<String, String>
    )

    private val lock = Any()

    @Volatile
    private var initializedFromAssets = false

    @Volatile
    private var loadedDb: LoadedDatabase? = null

    /**
     * Thread-safe, idempotent initialization from Android `assets/ir_database.json`
     * and `assets/flipper_irdb/catalog.json`.
     * Must be called before resolving profiles in production Android entry points.
     */
    fun init(context: Context) {
        if (initializedFromAssets) return
        synchronized(lock) {
            if (initializedFromAssets) return
            val legacyEntries = try {
                context.assets.open(ASSET_FILE_NAME).use { stream ->
                    parseJsonEntries(stream.bufferedReader(Charsets.UTF_8).use { it.readText() })
                }
            } catch (_: Exception) {
                null
            }
            val flipperEntries = try {
                context.assets.open(FLIPPER_CATALOG_FILE).use { stream ->
                    val catalogRaw = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    parseFlipperCatalog(catalogRaw) { relPath ->
                        try {
                            context.assets.open("$FLIPPER_IRDB_DIR/$relPath").use { irStream ->
                                irStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                            }
                        } catch (_: Exception) {
                            null
                        }
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
            val combined = mergeEntries(legacyEntries.orEmpty(), flipperEntries)
            if (combined.isNotEmpty()) {
                loadedDb = buildLoadedDatabase(combined)
                initializedFromAssets = true
            }
        }
    }

    private fun ensureLoaded(): LoadedDatabase {
        loadedDb?.let { return it }
        synchronized(lock) {
            loadedDb?.let { return it }
            val jvmLoaded = tryLoadFromClasspathOrDisk()
            if (jvmLoaded != null && jvmLoaded.profiles.isNotEmpty()) {
                loadedDb = jvmLoaded
                return jvmLoaded
            }
            val fallback = buildLoadedDatabase(minimalFallbackEntries())
            loadedDb = fallback
            return fallback
        }
    }

    private fun tryLoadFromClasspathOrDisk(): LoadedDatabase? {
        val legacyEntries = loadLegacyEntriesFromClasspathOrDisk() ?: return null
        val flipperEntries = loadFlipperEntriesFromClasspathOrDisk()
        val combined = mergeEntries(legacyEntries, flipperEntries)
        return if (combined.isNotEmpty()) buildLoadedDatabase(combined) else null
    }

    private fun loadLegacyEntriesFromClasspathOrDisk(): List<Pair<IrProfile, String>>? {
        val resourcePaths = listOf(
            ASSET_FILE_NAME,
            "assets/$ASSET_FILE_NAME"
        )
        for (path in resourcePaths) {
            try {
                val stream = IrDatabase::class.java.classLoader?.getResourceAsStream(path)
                    ?: IrDatabase::class.java.getResourceAsStream("/$path")
                if (stream != null) {
                    stream.use { s ->
                        val entries = parseJsonEntries(s.bufferedReader(Charsets.UTF_8).use { it.readText() })
                        if (entries.isNotEmpty()) return entries
                    }
                }
            } catch (_: Exception) {
            }
        }

        val diskCandidates = listOf(
            File("app/src/main/assets/$ASSET_FILE_NAME"),
            File("src/main/assets/$ASSET_FILE_NAME"),
            File("../app/src/main/assets/$ASSET_FILE_NAME")
        )
        for (file in diskCandidates) {
            try {
                if (file.isFile && file.canRead()) {
                    file.inputStream().use { s ->
                        val entries = parseJsonEntries(s.bufferedReader(Charsets.UTF_8).use { it.readText() })
                        if (entries.isNotEmpty()) return entries
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun loadFlipperEntriesFromClasspathOrDisk(): List<Pair<IrProfile, String>> {
        val resourcePrefixes = listOf(FLIPPER_IRDB_DIR, "assets/$FLIPPER_IRDB_DIR")
        for (prefix in resourcePrefixes) {
            try {
                val stream = IrDatabase::class.java.classLoader?.getResourceAsStream("$prefix/catalog.json")
                    ?: IrDatabase::class.java.getResourceAsStream("/$prefix/catalog.json")
                if (stream != null) {
                    val catalogRaw = stream.use { s -> s.bufferedReader(Charsets.UTF_8).use { it.readText() } }
                    val entries = parseFlipperCatalog(catalogRaw) { relPath ->
                        val irStream = IrDatabase::class.java.classLoader?.getResourceAsStream("$prefix/$relPath")
                            ?: IrDatabase::class.java.getResourceAsStream("/$prefix/$relPath")
                        irStream?.use { s -> s.bufferedReader(Charsets.UTF_8).use { it.readText() } }
                    }
                    if (entries.isNotEmpty()) return entries
                }
            } catch (_: Exception) {
            }
        }

        val diskDirs = listOf(
            File("app/src/main/assets/$FLIPPER_IRDB_DIR"),
            File("src/main/assets/$FLIPPER_IRDB_DIR"),
            File("../app/src/main/assets/$FLIPPER_IRDB_DIR")
        )
        for (dir in diskDirs) {
            val catalogFile = File(dir, "catalog.json")
            try {
                if (catalogFile.isFile && catalogFile.canRead()) {
                    val catalogRaw = catalogFile.readText(Charsets.UTF_8)
                    val entries = parseFlipperCatalog(catalogRaw) { relPath ->
                        val irFile = File(dir, relPath)
                        if (irFile.isFile && irFile.canRead()) irFile.readText(Charsets.UTF_8) else null
                    }
                    if (entries.isNotEmpty()) return entries
                }
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    internal fun parseFlipperCatalog(
        catalogRaw: String,
        readRelativeFile: (String) -> String?
    ): List<Pair<IrProfile, String>> {
        val root = JSONObject(catalogRaw)
        val schemaVersion = root.optInt("schemaVersion", -1)
        require(schemaVersion == SUPPORTED_SCHEMA_VERSION) {
            "Unsupported flipper_irdb catalog schemaVersion: $schemaVersion"
        }
        val arr = root.getJSONArray("entries")
        val result = ArrayList<Pair<IrProfile, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val id = obj.getString("id")
            val brand = obj.getString("brand")
            val brandGroup = obj.optString("brandGroup", "").trim().ifEmpty { brandGroupName(brand) }
            val category = ApplianceCategory.valueOf(obj.getString("category"))
            val description = obj.getString("description")
            val fileRel = obj.getString("file")
            val irText = readRelativeFile(fileRel) ?: continue
            val parsedSignals = FlipperIrParser.parse(irText).getOrNull() ?: continue
            val profile = FlipperIrParser.toIrProfile(
                id = id,
                brand = brand,
                category = category,
                description = description,
                signals = parsedSignals
            )
            if (profile.actions.isNotEmpty()) {
                result.add(profile to brandGroup)
            }
        }
        return result
    }

    private fun mergeEntries(
        legacy: List<Pair<IrProfile, String>>,
        extra: List<Pair<IrProfile, String>>
    ): List<Pair<IrProfile, String>> {
        if (extra.isEmpty()) return legacy
        val out = ArrayList<Pair<IrProfile, String>>(legacy.size + extra.size)
        val seenIds = HashSet<String>((legacy.size + extra.size) * 2)
        for (pair in legacy) {
            if (seenIds.add(pair.first.id)) {
                out.add(pair)
            }
        }
        for (pair in extra) {
            if (seenIds.add(pair.first.id)) {
                out.add(pair)
            }
        }
        return out
    }

    internal fun parseJson(raw: String): LoadedDatabase =
        buildLoadedDatabase(parseJsonEntries(raw))

    private fun parseJsonEntries(raw: String): List<Pair<IrProfile, String>> {
        val root = JSONObject(raw)
        val schemaVersion = root.optInt("schemaVersion", -1)
        require(schemaVersion == SUPPORTED_SCHEMA_VERSION) {
            "Unsupported ir_database.json schemaVersion: $schemaVersion"
        }
        val arr = root.getJSONArray("profiles")
        val entries = ArrayList<Pair<IrProfile, String>>(arr.length())
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val id = obj.getString("id")
            val brand = obj.getString("brand")
            val brandGroup = if (obj.has("brandGroup") && !obj.isNull("brandGroup")) {
                obj.getString("brandGroup").trim().ifEmpty { brandGroupName(brand) }
            } else {
                brandGroupName(brand)
            }
            val category = ApplianceCategory.valueOf(obj.getString("category"))
            val description = obj.getString("description")
            val defaultEncoding = if (obj.has("encoding") && !obj.isNull("encoding")) {
                IrEncoding.valueOf(obj.getString("encoding"))
            } else {
                IrEncoding.NEC
            }
            val defaultAddress = if (obj.has("address") && !obj.isNull("address")) {
                obj.getInt("address")
            } else {
                0
            }
            val defaultRepeats = if (obj.has("repeats") && !obj.isNull("repeats")) {
                obj.getInt("repeats").coerceAtLeast(1)
            } else {
                1
            }
            val acProtocol = if (obj.has("acProtocol") && !obj.isNull("acProtocol")) {
                obj.getString("acProtocol").trim().takeIf { it.isNotEmpty() }
            } else {
                null
            }

            val actionsObj = obj.getJSONObject("actions")
            val actions = LinkedHashMap<IrAction, IrFrameSpec>(actionsObj.length())
            val keyIter = actionsObj.keys()
            while (keyIter.hasNext()) {
                val actionKey = keyIter.next()
                val action = IrAction.values().firstOrNull { it.name == actionKey } ?: continue
                val actObj = actionsObj.getJSONObject(actionKey)
                val spec: IrFrameSpec = if (actObj.has("raw") && !actObj.isNull("raw")) {
                    val rawObj = actObj.getJSONObject("raw")
                    val freq = rawObj.getInt("freq")
                    val patArr = rawObj.getJSONArray("pattern")
                    val pat = IntArray(patArr.length()) { idx -> patArr.getInt(idx) }
                    IrFrameSpec.Raw(freq, pat)
                } else {
                    val cmd = actObj.getInt("cmd")
                    val enc = if (actObj.has("encoding") && !actObj.isNull("encoding")) {
                        IrEncoding.valueOf(actObj.getString("encoding"))
                    } else {
                        defaultEncoding
                    }
                    val addr = if (actObj.has("addr") && !actObj.isNull("addr")) {
                        actObj.getInt("addr")
                    } else {
                        defaultAddress
                    }
                    val repeats = if (actObj.has("repeats") && !actObj.isNull("repeats")) {
                        actObj.getInt("repeats").coerceAtLeast(1)
                    } else {
                        defaultRepeats
                    }
                    IrFrameSpec.Standard(enc, addr, cmd, repeats)
                }
                actions[action] = spec
            }

            entries.add(
                IrProfile(
                    id = id,
                    brand = brand,
                    category = category,
                    description = description,
                    actions = actions,
                    acProtocol = acProtocol
                ) to brandGroup
            )
        }
        return entries
    }

    private fun buildLoadedDatabase(entries: List<Pair<IrProfile, String>>): LoadedDatabase {
        val profiles = ArrayList<IrProfile>(entries.size)
        val byId = HashMap<String, IrProfile>(entries.size * 2)
        val byCategory = LinkedHashMap<ApplianceCategory, MutableList<IrProfile>>()
        val brandGroupsById = HashMap<String, String>(entries.size * 2)

        for (category in ApplianceCategory.values()) {
            byCategory[category] = mutableListOf()
        }
        for ((profile, brandGroup) in entries) {
            profiles.add(profile)
            byId[profile.id] = profile
            byCategory.getValue(profile.category).add(profile)
            brandGroupsById[profile.id] = brandGroup
        }
        return LoadedDatabase(
            profiles = profiles,
            byId = byId,
            byCategory = byCategory.mapValues { it.value.toList() },
            brandGroupsById = brandGroupsById
        )
    }

    private fun nec(addr: Int, cmd: Int, repeats: Int = 1) =
        IrFrameSpec.Standard(IrEncoding.NEC, addr, cmd, repeats)

    private fun samsung(addr: Int, cmd: Int) =
        IrFrameSpec.Standard(IrEncoding.SAMSUNG32, addr, cmd)

    private fun minimalFallbackEntries(): List<Pair<IrProfile, String>> = listOf(
        IrProfile(
            id = "tv_tcl",
            brand = "TCL (Template 1)",
            category = ApplianceCategory.TV,
            description = "TCL LED / Google TV (NEC 0x0E)",
            actions = mapOf(
                IrAction.POWER to nec(0x0E, 0xD5),
                IrAction.VOL_UP to nec(0x0E, 0xD2),
                IrAction.VOL_DOWN to nec(0x0E, 0xD3),
                IrAction.MUTE to nec(0x0E, 0xC0),
                IrAction.CH_UP to nec(0x0E, 0xD0),
                IrAction.CH_DOWN to nec(0x0E, 0xD1),
                IrAction.SOURCE to nec(0x0E, 0x5C),
                IrAction.MENU to nec(0x0E, 0xF0),
                IrAction.HOME to nec(0x0E, 0xF7),
                IrAction.UP to nec(0x0E, 0xA6),
                IrAction.DOWN to nec(0x0E, 0xA7),
                IrAction.LEFT to nec(0x0E, 0xA9),
                IrAction.RIGHT to nec(0x0E, 0xA8),
                IrAction.OK to nec(0x0E, 0x0B),
                IrAction.BACK to nec(0x0E, 0xD8),
                IrAction.INFO to nec(0x0E, 0xC3)
            )
        ) to "TCL",
        IrProfile(
            id = "ac_carrier",
            brand = "Carrier / Condura",
            category = ApplianceCategory.AIR_CONDITIONER,
            description = "Carrier & Condura split AC (stateful)",
            actions = mapOf(
                IrAction.AC_SWING to nec(0xB1, 0x6B),
                IrAction.AC_TIMER to nec(0xB1, 0x6C)
            ),
            acProtocol = "carrier_stateful"
        ) to "Carrier / Condura",
        IrProfile(
            id = "fan_asahi",
            brand = "Asahi",
            category = ApplianceCategory.FAN,
            description = "Asahi stand / tower fan (NEC IR)",
            actions = mapOf(
                IrAction.FAN_POWER to nec(0x01, 0x01),
                IrAction.FAN_SPEED to nec(0x01, 0x02),
                IrAction.FAN_OSCILLATE to nec(0x01, 0x03),
                IrAction.FAN_MODE to nec(0x01, 0x04),
                IrAction.FAN_TIMER to nec(0x01, 0x05)
            )
        ) to "Asahi",
        IrProfile(
            id = "audio_samsung",
            brand = "Samsung Soundbar",
            category = ApplianceCategory.AUDIO,
            description = "Samsung Soundbar / Home Theater (Samsung32 IR)",
            actions = mapOf(
                IrAction.POWER to samsung(0x2C, 0x02),
                IrAction.VOL_UP to samsung(0x2C, 0x07),
                IrAction.VOL_DOWN to samsung(0x2C, 0x0B),
                IrAction.MUTE to samsung(0x2C, 0x0F),
                IrAction.SOURCE to samsung(0x2C, 0x01)
            )
        ) to "Samsung Soundbar",
        IrProfile(
            id = "stb_cignal",
            brand = "Cignal TV",
            category = ApplianceCategory.SET_TOP_BOX,
            description = "Cignal HD / Digital Set-Top Box (NEC IR)",
            actions = mapOf(
                IrAction.POWER to nec(0x1C, 0x01),
                IrAction.VOL_UP to nec(0x1C, 0x02),
                IrAction.VOL_DOWN to nec(0x1C, 0x03),
                IrAction.MUTE to nec(0x1C, 0x04),
                IrAction.CH_UP to nec(0x1C, 0x05),
                IrAction.CH_DOWN to nec(0x1C, 0x06),
                IrAction.OK to nec(0x1C, 0x0E),
                IrAction.BACK to nec(0x1C, 0x0F),
                IrAction.HOME to nec(0x1C, 0x10)
            )
        ) to "Cignal TV",
        IrProfile(
            id = "proj_epson_fallback",
            brand = "Epson",
            category = ApplianceCategory.PROJECTOR,
            description = "Epson Projector (NEC IR fallback)",
            actions = mapOf(
                IrAction.POWER to nec(0x83, 0x90),
                IrAction.SOURCE to nec(0x83, 0x91),
                IrAction.UP to nec(0x83, 0x92),
                IrAction.DOWN to nec(0x83, 0x93),
                IrAction.LEFT to nec(0x83, 0x94),
                IrAction.RIGHT to nec(0x83, 0x95),
                IrAction.OK to nec(0x83, 0x96),
                IrAction.MENU to nec(0x83, 0x97)
            )
        ) to "Epson",
        IrProfile(
            id = "stream_roku_fallback",
            brand = "Roku",
            category = ApplianceCategory.STREAMING,
            description = "Roku Streaming Player (NEC IR fallback)",
            actions = mapOf(
                IrAction.POWER to nec(0xC7, 0x17),
                IrAction.HOME to nec(0xC7, 0x03),
                IrAction.OK to nec(0xC7, 0x2A),
                IrAction.BACK to nec(0xC7, 0x66),
                IrAction.UP to nec(0xC7, 0x19),
                IrAction.DOWN to nec(0xC7, 0x33),
                IrAction.LEFT to nec(0xC7, 0x1E),
                IrAction.RIGHT to nec(0xC7, 0x2D)
            )
        ) to "Roku",
        IrProfile(
            id = "dvd_sony_fallback",
            brand = "Sony Blu-ray",
            category = ApplianceCategory.DVD_BLURAY,
            description = "Sony Blu-ray / DVD Player (SIRC20 IR fallback)",
            actions = mapOf(
                IrAction.POWER to IrFrameSpec.Standard(IrEncoding.SONY_SIRC_20, 0x0E2A, 0x15),
                IrAction.PLAY to IrFrameSpec.Standard(IrEncoding.SONY_SIRC_20, 0x0E2A, 0x32),
                IrAction.PAUSE to IrFrameSpec.Standard(IrEncoding.SONY_SIRC_20, 0x0E2A, 0x39),
                IrAction.STOP to IrFrameSpec.Standard(IrEncoding.SONY_SIRC_20, 0x0E2A, 0x38),
                IrAction.EJECT to IrFrameSpec.Standard(IrEncoding.SONY_SIRC_20, 0x0E2A, 0x16)
            )
        ) to "Sony",
        IrProfile(
            id = "led_generic_fallback",
            brand = "Generic RGB",
            category = ApplianceCategory.LED_LIGHTING,
            description = "Generic RGB LED Strip (NEC IR fallback)",
            actions = mapOf(
                IrAction.POWER to nec(0x00, 0x40),
                IrAction.BRIGHTNESS_UP to nec(0x00, 0x5C),
                IrAction.BRIGHTNESS_DOWN to nec(0x00, 0x5D),
                IrAction.LED_MODE to nec(0x00, 0x0B),
                IrAction.LED_RED to nec(0x00, 0x58),
                IrAction.LED_GREEN to nec(0x00, 0x59),
                IrAction.LED_BLUE to nec(0x00, 0x45),
                IrAction.LED_WHITE to nec(0x00, 0x44)
            )
        ) to "Generic RGB"
    ) + IrExtendedTemplates.profiles

    fun profilesFor(category: ApplianceCategory): List<IrProfile> =
        ensureLoaded().byCategory[category].orEmpty()

    fun brandGroupName(profileBrand: String): String =
        profileBrand.substringBefore(" (Template").substringBefore(" (Alt").trim()

    fun brandGroupsFor(category: ApplianceCategory): List<Pair<String, List<IrProfile>>> {
        val db = ensureLoaded()
        val grouped = LinkedHashMap<String, MutableList<IrProfile>>()
        for (p in db.byCategory[category].orEmpty()) {
            val group = db.brandGroupsById[p.id] ?: brandGroupName(p.brand)
            grouped.getOrPut(group) { mutableListOf() }.add(p)
        }
        return grouped.entries.map {
            it.key to it.value.sortedBy { p -> if (p.id.startsWith("flipper_")) 0 else 1 }
        }
    }

    fun findProfile(id: String): IrProfile? =
        ensureLoaded().byId[id]

    fun defaultProfile(category: ApplianceCategory): IrProfile =
        profilesFor(category).first()

    fun toIrAction(key: RemoteKey): IrAction = when (key) {
        RemoteKey.UP -> IrAction.UP
        RemoteKey.DOWN -> IrAction.DOWN
        RemoteKey.LEFT -> IrAction.LEFT
        RemoteKey.RIGHT -> IrAction.RIGHT
        RemoteKey.OK -> IrAction.OK
        RemoteKey.ENTER -> IrAction.OK
        RemoteKey.BACK -> IrAction.BACK
        RemoteKey.HOME -> IrAction.HOME
        RemoteKey.MENU -> IrAction.MENU
        RemoteKey.POWER -> IrAction.POWER
        RemoteKey.SOURCE -> IrAction.SOURCE
        RemoteKey.VOL_UP -> IrAction.VOL_UP
        RemoteKey.VOL_DOWN -> IrAction.VOL_DOWN
        RemoteKey.MUTE -> IrAction.MUTE
        RemoteKey.CH_UP -> IrAction.CH_UP
        RemoteKey.CH_DOWN -> IrAction.CH_DOWN
        RemoteKey.PLAY -> IrAction.PLAY
        RemoteKey.PAUSE -> IrAction.PAUSE
        RemoteKey.REWIND -> IrAction.REWIND
        RemoteKey.FAST_FORWARD -> IrAction.FAST_FORWARD
        RemoteKey.DIGIT_0 -> IrAction.DIGIT_0
        RemoteKey.DIGIT_1 -> IrAction.DIGIT_1
        RemoteKey.DIGIT_2 -> IrAction.DIGIT_2
        RemoteKey.DIGIT_3 -> IrAction.DIGIT_3
        RemoteKey.DIGIT_4 -> IrAction.DIGIT_4
        RemoteKey.DIGIT_5 -> IrAction.DIGIT_5
        RemoteKey.DIGIT_6 -> IrAction.DIGIT_6
        RemoteKey.DIGIT_7 -> IrAction.DIGIT_7
        RemoteKey.DIGIT_8 -> IrAction.DIGIT_8
        RemoteKey.DIGIT_9 -> IrAction.DIGIT_9
    }

    fun toIrAction(shortcut: TvShortcut): IrAction? = when (shortcut) {
        TvShortcut.SETTINGS -> IrAction.MENU
        TvShortcut.INFO -> IrAction.INFO
        TvShortcut.WIFI,
        TvShortcut.BLUETOOTH,
        TvShortcut.GUIDE,
        TvShortcut.CAPTIONS,
        TvShortcut.SLEEP,
        TvShortcut.PICTURE_MODE,
        TvShortcut.AUDIO_OUTPUT -> null
    }
}
