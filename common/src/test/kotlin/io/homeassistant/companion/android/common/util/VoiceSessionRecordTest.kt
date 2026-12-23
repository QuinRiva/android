package io.homeassistant.companion.android.common.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class VoiceSessionRecordTest {

    private lateinit var context: Context

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        context.getSharedPreferences("house_voice_session", Context.MODE_PRIVATE).edit().clear().commit()
        VoiceSessionRecord.reset()
    }

    @After
    fun tearDown() {
        VoiceSessionRecord.reset()
    }

    private fun startSession(action: String = "android.intent.action.VOICE_COMMAND") {
        VoiceSessionRecord.start(context, build = "test (1)", action = action, locked = true, armed = true)
    }

    @Test
    fun `The session record's attribute names are the ones the trial kit reads (plan-app section 6)`() {
        assertEquals(
            listOf(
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
            ),
            VoiceSessionRecord.ATTRIBUTES,
        )
        assertEquals("previous", VoiceSessionRecord.PREVIOUS)
    }

    @Test
    fun `Given a published session when read then every attribute is reported with the outcome as state`() {
        startSession()
        VoiceSessionRecord.set("routed", true)
        VoiceSessionRecord.set("stage", "run-end")
        VoiceSessionRecord.set("reply", "finished")
        VoiceSessionRecord.addAudio(VOICE_SAMPLE_RATE * 2) // One second of 16-bit mono
        VoiceSessionRecord.publish()

        val snapshot = VoiceSessionRecord.read(context)!!

        assertEquals("earbuds", snapshot.state)
        assertEquals(VoiceSessionRecord.ATTRIBUTES.toSet() + "previous", snapshot.attributes.keys)
        assertEquals(1L, snapshot.attributes["session"])
        assertEquals(1000L, snapshot.attributes["audio_ms"])
        assertEquals(true, snapshot.attributes["locked"])
        assertEquals("android.intent.action.VOICE_COMMAND", snapshot.attributes["action"])
        assertEquals(emptyList<String>(), snapshot.attributes["previous"])
    }

    @Test
    fun `Given a second session when read then the first is kept in previous with its state`() {
        startSession()
        VoiceSessionRecord.set("stage", "run-end")
        VoiceSessionRecord.publish()
        startSession()
        VoiceSessionRecord.set("stage", "stt-end")
        VoiceSessionRecord.set("error", "stt-no-text-recognized")
        VoiceSessionRecord.publish()

        val snapshot = VoiceSessionRecord.read(context)!!

        assertEquals("failed", snapshot.state)
        assertEquals(2L, snapshot.attributes["session"])
        val previous = snapshot.attributes["previous"] as List<*>
        assertEquals(1, previous.size)
        val first = Json.parseToJsonElement(previous.single() as String).jsonObject
        assertEquals("1", first.getValue("session").jsonPrimitive.content)
        assertEquals("phone", first.getValue("state").jsonPrimitive.content)
        assertEquals("new_launch", first.getValue("closed_by").jsonPrimitive.content)
    }

    @Test
    fun `Given many sessions when read then only the five before the last are kept`() {
        repeat(8) {
            startSession()
            VoiceSessionRecord.publish()
        }

        val snapshot = VoiceSessionRecord.read(context)!!

        assertEquals(8L, snapshot.attributes["session"])
        assertEquals(VoiceSessionRecord.KEEP_PREVIOUS, (snapshot.attributes["previous"] as List<*>).size)
    }

    @Test
    fun `Given routed with no reply or not routed when deciding the outcome then it says so`() {
        val answered = VoiceSessionRecord.blank().apply { this["stage"] = "run-end" }

        assertEquals("phone", VoiceSessionRecord.outcome(answered))
        assertEquals("earbuds_no_reply", VoiceSessionRecord.outcome(answered + ("routed" to true)))
        assertEquals("failed", VoiceSessionRecord.outcome(answered + ("recorder_error" to "init_failed")))
        assertEquals("failed", VoiceSessionRecord.outcome(VoiceSessionRecord.blank()))
    }

    @Test
    fun `Given no session was ever started when read then there is nothing to report`() {
        VoiceSessionRecord.set("stage", "run-end")
        VoiceSessionRecord.publish()

        assertNull(VoiceSessionRecord.read(context))
    }
}
