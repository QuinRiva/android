package io.homeassistant.companion.android.sensors

import android.content.Context
import androidx.test.core.app.ApplicationProvider.getApplicationContext
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import io.homeassistant.companion.android.common.data.servers.ServerManager
import io.homeassistant.companion.android.common.sensors.SensorRepository
import io.homeassistant.companion.android.common.util.VoiceSessionRecord
import io.homeassistant.companion.android.common.util.mdiName
import io.homeassistant.companion.android.testing.unit.seedFakeAndroidId
import javax.inject.Inject
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class VoiceSessionSensorManagerTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @Inject
    internal lateinit var sensorRepository: SensorRepository

    @Inject
    internal lateinit var serverManager: ServerManager

    private val id = VoiceSessionSensorManager.lastVoiceSession.id
    private val icon = VoiceSessionSensorManager.lastVoiceSession.statelessIcon.mdiName

    @Before
    fun setUp() {
        getApplicationContext<Context>().seedFakeAndroidId()
        hiltRule.inject()
        VoiceSessionRecord.reset()
    }

    @After
    fun tearDown() {
        VoiceSessionRecord.reset()
    }

    private fun session() {
        VoiceSessionRecord.start(getApplicationContext(), build = "test (1)", action = null, locked = false, armed = false)
        VoiceSessionRecord.set("stage", "run-end")
        VoiceSessionRecord.publish()
    }

    /** What the sensor updater does once Home Assistant accepted the update. */
    private suspend fun sent(state: String) = sensorRepository.updateLastSentStateAndIcon(id, 1, state, icon)

    @Test
    fun `Given a sent session when the next one has the same outcome then it is sent again`() = runTest {
        sensorRepository.setSensorEnabled(id, listOf(1), true)
        val manager = VoiceSessionSensorManager(getApplicationContext(), sensorRepository, serverManager)
        session()
        manager.requestSensorUpdate()
        sent("phone")

        session()
        manager.requestSensorUpdate()

        val sensor = sensorRepository.get(id).single()
        assertEquals("phone", sensor.state)
        assertNull(sensor.lastSentState)
        assertEquals("2", sensorRepository.getFull(id).values.single().single { it.name == "session" }.value)
    }
}
