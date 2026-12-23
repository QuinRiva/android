package io.homeassistant.companion.android.sensors

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.timoptr.mdiicons.Mdi
import io.github.timoptr.mdiicons.generated.Microphone
import io.homeassistant.companion.android.common.R as commonR
import io.homeassistant.companion.android.common.data.servers.ServerManager
import io.homeassistant.companion.android.common.sensors.ProvidesSensor
import io.homeassistant.companion.android.common.sensors.SensorManager
import io.homeassistant.companion.android.common.sensors.SensorRepository
import io.homeassistant.companion.android.common.util.VoiceSessionRecord
import javax.inject.Inject
import javax.inject.Singleton

/**
 * House build: reports the [VoiceSessionRecord] of the last voice session, so every attempt says
 * which link it reached (plan-app.mdx §6). Its state is the outcome: `earbuds`, `earbuds_no_reply`,
 * `phone` or `failed`.
 */
@Singleton
class VoiceSessionSensorManager @Inject constructor(
    @ApplicationContext override val applicationContext: Context,
    override val sensorRepository: SensorRepository,
    override val serverManager: ServerManager,
) : SensorManager {
    companion object {
        @ProvidesSensor
        val lastVoiceSession = SensorManager.BasicSensor(
            "last_voice_session",
            "sensor",
            commonR.string.sensor_name_last_voice_session,
            commonR.string.sensor_description_last_voice_session,
            Mdi.Microphone,
            entityCategory = SensorManager.ENTITY_CATEGORY_DIAGNOSTIC,
            enabledByDefault = true,
        )
    }

    /** The record last handed to [onSensorUpdated], to force a send when only its attributes changed. */
    private var lastReported: VoiceSessionRecord.Snapshot? = null

    override val name: Int
        get() = commonR.string.sensor_name_voice_session

    override suspend fun getAvailableSensors(): List<SensorManager.BasicSensor> = listOf(lastVoiceSession)

    override fun requiredPermissions(sensorId: String): Array<String> = emptyArray()

    override suspend fun requestSensorUpdate() {
        if (!isEnabled(lastVoiceSession)) return
        val snapshot = VoiceSessionRecord.read(applicationContext) ?: return
        // The app sends a sensor only when its state or icon changed; a new session with the same
        // outcome, or the close adding closed_by to the same session, changes only the attributes
        onSensorUpdated(
            lastVoiceSession,
            snapshot.state,
            lastVoiceSession.statelessIcon,
            snapshot.attributes,
            forceUpdate = snapshot != lastReported,
        )
        lastReported = snapshot
    }
}
