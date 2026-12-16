package com.harold.tvremote

enum class BrandProtocol {
    SAMSUNG_TIZEN,
    ANDROID_TV_V2,
    IR_ONLY
}

enum class ConnectionMode(val label: String) {
    WIFI("Wi-Fi"),
    WIFI_INPUT("Wi-Fi Input"),
    BLUETOOTH("Bluetooth"),
    IR("IR Blaster")
}

enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark")
}

/** TV brands the app can control. [appFieldLabel] names the app registry field for that brand. */
enum class Brand(
    val label: String,
    val appFieldLabel: String,
    val protocol: BrandProtocol,
    val irBrandId: String,
    val pairingHint: String
) {
    SAMSUNG(
        label = "Samsung",
        appFieldLabel = "App ID",
        protocol = BrandProtocol.SAMSUNG_TIZEN,
        irBrandId = "samsung",
        pairingHint = "The first time, the TV shows a pop-up. Choose Allow."
    ),
    TCL_GOOGLE_TV(
        label = "TCL Google TV",
        appFieldLabel = "Package name or link",
        protocol = BrandProtocol.ANDROID_TV_V2,
        irBrandId = "tcl",
        pairingHint = "The first time, the TV shows a code. Type it in the box that opens here."
    ),
    COOCAA(
        label = "Coocaa",
        appFieldLabel = "Package name or link",
        protocol = BrandProtocol.ANDROID_TV_V2,
        irBrandId = "coocaa",
        pairingHint = "The first time, the TV shows a code. Type it in the box that opens here."
    ),
    DEVANT(
        label = "Devant / Skyworth",
        appFieldLabel = "Package name or link",
        protocol = BrandProtocol.ANDROID_TV_V2,
        irBrandId = "devant",
        pairingHint = "The first time, the TV shows a code. Type it in the box that opens here."
    ),
    PHILIPS(
        label = "Philips",
        appFieldLabel = "Package name or link",
        protocol = BrandProtocol.ANDROID_TV_V2,
        irBrandId = "philips",
        pairingHint = "The first time, the TV shows a code. Type it in the box that opens here."
    ),
    SONY(
        label = "Sony",
        appFieldLabel = "Package name or link",
        protocol = BrandProtocol.ANDROID_TV_V2,
        irBrandId = "sony",
        pairingHint = "The first time, the TV shows a code. Type it in the box that opens here."
    ),
    GENERIC_ANDROID_TV(
        label = "Android / Google TV",
        appFieldLabel = "Package name or link",
        protocol = BrandProtocol.ANDROID_TV_V2,
        irBrandId = "generic",
        pairingHint = "The first time, the TV shows a code. Type it in the box that opens here."
    ),
    ASTRON(
        label = "Astron (IR / Legacy)",
        appFieldLabel = "Package name or link",
        protocol = BrandProtocol.IR_ONLY,
        irBrandId = "astron",
        pairingHint = "Astron non-Android TVs use IR Blaster mode. For Android models, select Android / Google TV."
    )
}

val Brand.supportsWifi: Boolean
    get() = protocol != BrandProtocol.IR_ONLY

object BrandRegistry {
    fun allBrands(): List<Brand> = Brand.values().toList()

    fun wifiSupportedBrands(): List<Brand> = Brand.values().filter { it.supportsWifi }

    fun controllerFor(brand: Brand, host: String, savedToken: String?): TvController? = when (brand.protocol) {
        BrandProtocol.SAMSUNG_TIZEN -> SamsungTvClient(host, savedToken)
        BrandProtocol.ANDROID_TV_V2 -> GoogleTvClient(host, savedToken)
        BrandProtocol.IR_ONLY -> null
    }

    fun serviceTypeFor(brand: Brand): String? = when (brand.protocol) {
        BrandProtocol.SAMSUNG_TIZEN -> "_samsungmsf._tcp."
        BrandProtocol.ANDROID_TV_V2 -> GoogleTvProtocol.SERVICE_TYPE
        BrandProtocol.IR_ONLY -> null
    }
}
