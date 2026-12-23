package io.homeassistant.companion.android.assist

import android.content.Context
import android.media.AudioManager
import app.cash.turbine.turbineScope
import io.homeassistant.companion.android.assist.service.WakeWordCommand
import io.homeassistant.companion.android.assist.service.WakeWordListeningUseCase
import io.homeassistant.companion.android.assist.wakeword.WakeWordListenerFactory
import io.homeassistant.companion.android.assist.wakeword.WakeWordListenerStopReason
import io.homeassistant.companion.android.common.assist.DefaultAssistAudioStrategy
import io.homeassistant.companion.android.common.util.BluetoothVoiceRoute
import io.homeassistant.companion.android.common.util.VoiceAudioRecorder
import io.homeassistant.companion.android.settings.assist.AssistConfigManager
import io.homeassistant.companion.android.util.microWakeWordModelConfigs
import io.mockk.Runs
import io.mockk.coEvery
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.slot
import io.mockk.unmockkObject
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class AssistAudioStrategyFactoryTest {

    private lateinit var voiceAudioRecorder: VoiceAudioRecorder
    private lateinit var wakeWordListenerFactory: WakeWordListenerFactory
    private lateinit var assistConfigManager: AssistConfigManager
    private val wakeWordListeningUseCase = WakeWordListeningUseCase()
    private lateinit var context: Context
    private lateinit var factory: AssistAudioStrategyFactory

    @BeforeEach
    fun setUp() {
        voiceAudioRecorder = mockk(relaxed = true)
        wakeWordListenerFactory = mockk(relaxed = true)
        assistConfigManager = mockk(relaxed = true)
        context = mockk(relaxed = true) {
            every { getSystemService(AudioManager::class.java) } returns mockk<AudioManager>()
        }
        factory = AssistAudioStrategyFactory(
            voiceAudioRecorder = voiceAudioRecorder,
            wakeWordListenerFactory = wakeWordListenerFactory,
            assistConfigManager = assistConfigManager,
            wakeWordListeningUseCase = wakeWordListeningUseCase,
        )
    }

    @Test
    fun `Given no wake word phrase When create called Then returns DefaultAssistAudioStrategy`() {
        val strategy = factory.create(context = context, wakeWordPhrase = null)

        assertInstanceOf(DefaultAssistAudioStrategy::class.java, strategy)
    }

    @Test
    fun `Given the voice screen's strategy When it requests and abandons focus Then the Bluetooth voice route is acquired and told capture stopped`() {
        mockkObject(BluetoothVoiceRoute)
        try {
            every { BluetoothVoiceRoute.acquire(any()) } just Runs
            every { BluetoothVoiceRoute.captureStopped() } just Runs
            val appContext = mockk<Context>(relaxed = true)
            val screenContext = mockk<Context>(relaxed = true) {
                every { applicationContext } returns appContext
                every { getSystemService(AudioManager::class.java) } returns null
                every { getSystemService(any<String>()) } returns null
            }
            val strategy = factory.create(context = screenContext, wakeWordPhrase = null)

            strategy.requestFocus()
            strategy.abandonFocus()

            verify(exactly = 1) { BluetoothVoiceRoute.acquire(appContext) }
            verify(exactly = 1) { BluetoothVoiceRoute.captureStopped() }
        } finally {
            unmockkObject(BluetoothVoiceRoute)
        }
    }

    @Test
    fun `Given wake word phrase provided When create called Then returns WakeWordAssistAudioStrategy`() {
        val strategy = factory.create(context = context, wakeWordPhrase = "hey_jarvis")

        assertInstanceOf(WakeWordAssistAudioStrategy::class.java, strategy)
    }

    @Test
    fun `Given wake word strategy When its listener stops Then resume the background wake word listener`() = runTest {
        val onListenerStopped = slot<(WakeWordListenerStopReason) -> Unit>()
        every { wakeWordListenerFactory.create(any(), any(), capture(onListenerStopped)) } returns mockk(relaxed = true)
        coEvery { assistConfigManager.getAvailableModels() } returns microWakeWordModelConfigs
        val strategy = factory.create(context = context, wakeWordPhrase = microWakeWordModelConfigs[0].wakeWord)

        turbineScope {
            val commands = wakeWordListeningUseCase.commands.testIn(this)
            // Collecting creates and starts the listener
            val detections = strategy.wakeWordDetected.testIn(this)

            onListenerStopped.captured(WakeWordListenerStopReason.Stopped)

            assertEquals(WakeWordCommand.Resume, commands.awaitItem())
            commands.cancelAndConsumeRemainingEvents()
            detections.cancelAndConsumeRemainingEvents()
        }
    }
}
