package com.harold.tvremote

/** Brand-neutral remote keys. Each controller maps these to its own key names or codes. */
enum class RemoteKey {
    UP, DOWN, LEFT, RIGHT, OK, ENTER, BACK, HOME, MENU, POWER, SOURCE,
    VOL_UP, VOL_DOWN, MUTE, CH_UP, CH_DOWN,
    PLAY, PAUSE, REWIND, FAST_FORWARD,
    DIGIT_0, DIGIT_1, DIGIT_2, DIGIT_3, DIGIT_4, DIGIT_5, DIGIT_6, DIGIT_7, DIGIT_8, DIGIT_9
}

/** Advanced TV shortcuts exposed in the Advanced controls section. */
enum class TvShortcut(val label: String) {
    SETTINGS("Settings"),
    WIFI("Wi-Fi"),
    BLUETOOTH("Bluetooth"),
    INFO("Info"),
    GUIDE("Guide"),
    CAPTIONS("Captions"),
    SLEEP("Sleep"),
    PICTURE_MODE("Picture"),
    AUDIO_OUTPUT("Audio out")
}

/** Result of asking a TV to do something. NotSupported carries a message the UI can show. */
sealed class SendResult {
    object Ok : SendResult()
    data class NotSupported(val message: String) : SendResult()
}

/** Controllers that pair with a code shown on the TV (Google TV). */
interface PairingCapable {
    /** Called when the TV is showing a code and the app should ask for it. */
    var onPairingNeeded: (() -> Unit)?

    /** Returns an error message when the code is malformed, or null when it was accepted for checking. */
    fun submitPairingCode(code: String): String?
}

interface TvController {
    var onStatus: ((String) -> Unit)?
    var onApps: ((List<TvApp>) -> Unit)?

    /** Called with a non-fatal notice or guidance message for the user. */
    var onNotice: ((String) -> Unit)?

    /** Called with a pairing token (Samsung) once the TV hands one out, so it can be saved. */
    var onToken: ((String) -> Unit)?

    fun connect()
    fun close()
    fun sendKey(key: RemoteKey): SendResult
    fun sendShortcut(shortcut: TvShortcut): SendResult
    fun sendText(text: String): SendResult
    fun moveCursor(dx: Int, dy: Int): SendResult

    /** [target] is a Samsung app ID, or a package name or link on Google TV. */
    fun launchApp(target: String): SendResult
    fun listApps(): SendResult
}

/** Controllers capable of full PC / Android keyboard & mouse input (Bluetooth HID, Wi-Fi / Wi-Fi Direct). */
interface PcInputCapable {
    fun sendPcKey(key: PcKey): SendResult
    fun sendCombo(modifier: Int, usage: Int): SendResult
    fun sendChar(c: Char): SendResult
    fun pressKey(modifier: Int, usage: Int)
    fun releaseKeys()
    fun mouseClick(buttonMask: Int): SendResult
    fun mouseScroll(delta: Int): SendResult
    fun mouseDown(buttonMask: Int)
    fun mouseUp()
    fun mouseDrag(buttonMask: Int, dx: Int, dy: Int)
}
