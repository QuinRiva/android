package io.homeassistant.companion.android.common.util

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.os.Build
import android.os.SystemClock
import androidx.annotation.VisibleForTesting
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import io.homeassistant.companion.android.common.sensors.SensorReceiverBase
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import timber.log.Timber

private const val PREFS = "house_voice_session"
private const val KEY_COUNTER = "counter"
private const val KEY_CURRENT = "current"
private const val KEY_PREVIOUS = "previous"
private const val MS_PER_SECOND = 1000L
private const val BYTES_PER_SAMPLE = 2L

/**
 * House build: the record of one voice session, which the "Last voice session" sensor reports to
 * Home Assistant so each attempt on the phone says which link it reached. It holds no words and no
 * sound.
 *
 * A session starts when the Assist screen is opened ([start]); the app's pieces fill in its
 * attributes as they happen; [publish] stores it and asks the sensors to update, which happens when
 * the Bluetooth route is released and when the screen closes. The next [start] moves the stored
 * session into [PREVIOUS], which keeps the [KEEP_PREVIOUS] before it, so sessions made with no
 * signal still arrive later.
 *
 * Every attribute is always present. A value not reached is an empty string, a flag not reached is
 * false, and the `_ms` values are milliseconds from the moment the screen was opened.
 */
object VoiceSessionRecord {
    /** The attribute names, fixed by plan-app.mdx §6 and read by the house trial kit. Never rename one. */
    val ATTRIBUTES = listOf(
        "build",
        "session",
        "at",
        "action",
        "locked",
        "armed",
        "bt_permission",
        "wake_word",
        "devices",
        "chosen",
        "answered",
        "answer_ms",
        "retried",
        "link_ms",
        "routed",
        "source",
        "audio_ms",
        "recorder_error",
        "chime",
        "chime_ms",
        "stage",
        "error",
        "reply",
        "closed_by",
        "paused_ms",
        "released_by",
    )

    /** The attribute holding earlier sessions, newest first, each a JSON object with [ATTRIBUTES] and `state`. */
    const val PREVIOUS = "previous"
    const val KEEP_PREVIOUS = 5

    const val EARBUDS = "earbuds"
    const val EARBUDS_NO_REPLY = "earbuds_no_reply"
    const val PHONE = "phone"
    const val FAILED = "failed"

    private val FLAGS = setOf("locked", "armed", "bt_permission", "wake_word", "answered", "retried", "routed")
    private val HOME_ANSWERED_STAGES = setOf("intent-end", "tts-start", "tts-end", "run-end")

    private val lock = Any()
    private var appContext: Context? = null
    private var current: Map<String, Any>? = null
    private var startedAt = 0L
    private var audioBytes = 0L

    /** A stored session as the sensor reports it. */
    data class Snapshot(val state: String, val attributes: Map<String, Any>)

    /** Starts the record of a session opened by [action]; ends the one before it first. */
    fun start(context: Context, build: String, action: String?, locked: Boolean, armed: Boolean) {
        val app = context.applicationContext
        set("closed_by", "new_launch", once = true)
        publish()
        val btPermission = SdkVersion.isAtLeast(Build.VERSION_CODES.S) &&
            ContextCompat.checkSelfPermission(app, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        synchronized(lock) {
            val session = prefs.getInt(KEY_COUNTER, 0) + 1
            val history = (listOfNotNull(prefs.getString(KEY_CURRENT, null)) + readHistory(prefs)).take(KEEP_PREVIOUS)
            prefs.edit {
                putInt(KEY_COUNTER, session)
                remove(KEY_CURRENT)
                putString(KEY_PREVIOUS, JsonArray(history.map { JsonPrimitive(it) }).toString())
            }
            appContext = app
            startedAt = SystemClock.elapsedRealtime()
            audioBytes = 0
            current = blank() + mapOf(
                "build" to build,
                "session" to session,
                "at" to SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date()),
                "action" to action.orEmpty(),
                "locked" to locked,
                "armed" to armed,
                "bt_permission" to btPermission,
            )
        }
    }

    /**
     * Sets [name] in the current session, or only when it has no value yet if [once]. Does nothing
     * when no session was started.
     */
    fun set(name: String, value: Any, once: Boolean = false) {
        synchronized(lock) {
            val session = current ?: return
            if (!once || session[name] == "" || session[name] == false) current = session + (name to value)
        }
    }

    /** Sets [name] to the milliseconds since the session started, or only when it has no value yet if [once]. */
    fun markMs(name: String, once: Boolean = false) {
        set(name, SystemClock.elapsedRealtime() - startedAt, once)
    }

    /** Counts [bytes] of 16-bit mono sound at [sampleRate] sent home. */
    fun addAudio(bytes: Int, sampleRate: Int = VOICE_SAMPLE_RATE) {
        synchronized(lock) {
            val session = current ?: return
            audioBytes += bytes
            current = session + ("audio_ms" to audioBytes * MS_PER_SECOND / BYTES_PER_SAMPLE / sampleRate)
        }
    }

    /** Stores the current session and asks the sensors to send it home. */
    fun publish() {
        val pending = synchronized(lock) {
            val session = current
            val context = appContext
            if (session == null || context == null) null else context to session.toJson().toString()
        } ?: return
        val (context, json) = pending
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit { putString(KEY_CURRENT, json) }
        try {
            context.sendBroadcast(Intent(SensorReceiverBase.ACTION_UPDATE_SENSORS).setPackage(context.packageName))
        } catch (e: SecurityException) {
            Timber.w(e, "Failed to request a sensor update for the voice session")
        }
    }

    /** The last stored session with the ones before it, or null when there has been none. */
    fun read(context: Context): Snapshot? {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val history = readHistory(prefs)
        val stored = prefs.getString(KEY_CURRENT, null) ?: history.firstOrNull()
        val session = stored?.let { json -> runCatching { sessionFromJson(json) }.getOrNull() }
        return session?.let {
            Snapshot(outcome(it), it + (PREVIOUS to history.filter { entry -> entry != stored }))
        }
    }

    /** The session's outcome, which is the sensor's state. */
    @VisibleForTesting
    fun outcome(session: Map<String, Any>): String {
        val homeAnswered = session["stage"] in HOME_ANSWERED_STAGES
        return when {
            session["error"] != "" || session["recorder_error"] != "" || !homeAnswered -> FAILED
            session["routed"] == true -> if (session["reply"] == "finished") EARBUDS else EARBUDS_NO_REPLY
            else -> PHONE
        }
    }

    /** A session with every attribute at its "not reached" value. */
    @VisibleForTesting
    fun blank(): Map<String, Any> = ATTRIBUTES.associateWith<String, Any> {
        when (it) {
            in FLAGS -> false
            "devices" -> emptyList<String>()
            "reply" -> "none"
            else -> ""
        }
    }

    @VisibleForTesting
    fun reset() {
        synchronized(lock) {
            current = null
            appContext = null
        }
    }
}

/** A call-audio device as the session record lists it: its type constant, then its name. */
fun AudioDeviceInfo.recordName(): String = "${typeName(type)} $productName"

private fun readHistory(prefs: SharedPreferences): List<String> = runCatching {
    Json.parseToJsonElement(prefs.getString(KEY_PREVIOUS, null) ?: "[]").jsonArray.map { it.jsonPrimitive.content }
}.getOrDefault(emptyList())

private fun Map<String, Any>.toJson(): JsonObject = JsonObject(
    mapValues { (_, value) ->
        when (value) {
            is List<*> -> JsonArray(value.map { JsonPrimitive(it.toString()) })
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
    } + ("state" to JsonPrimitive(VoiceSessionRecord.outcome(this))),
)

private fun sessionFromJson(json: String): Map<String, Any> {
    val stored = Json.parseToJsonElement(json).jsonObject
    return VoiceSessionRecord.blank().mapValues { (key, blank) ->
        when (val element = stored[key]) {
            null -> blank
            is JsonArray -> element.map { it.jsonPrimitive.content }
            else -> element.jsonPrimitive.let { value ->
                if (value.isString) value.content else value.booleanOrNull ?: value.longOrNull ?: value.content
            }
        }
    }
}

@SuppressLint("InlinedApi") // Only the values of the constants are compared
private fun typeName(type: Int): String = when (type) {
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "TYPE_BLUETOOTH_SCO"
    AudioDeviceInfo.TYPE_BLE_HEADSET -> "TYPE_BLE_HEADSET"
    AudioDeviceInfo.TYPE_BLE_SPEAKER -> "TYPE_BLE_SPEAKER"
    AudioDeviceInfo.TYPE_HEARING_AID -> "TYPE_HEARING_AID"
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "TYPE_BUILTIN_EARPIECE"
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "TYPE_BUILTIN_SPEAKER"
    AudioDeviceInfo.TYPE_WIRED_HEADSET -> "TYPE_WIRED_HEADSET"
    AudioDeviceInfo.TYPE_USB_HEADSET -> "TYPE_USB_HEADSET"
    else -> "TYPE_$type"
}
