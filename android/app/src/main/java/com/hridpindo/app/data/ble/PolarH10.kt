package com.hridpindo.app.data.ble

import android.content.Context
import android.util.Log
import com.polar.sdk.api.PolarBleApi
import com.polar.sdk.api.PolarBleApiCallback
import com.polar.sdk.api.PolarBleApiDefaultImpl
import com.polar.sdk.api.PolarH10OfflineExerciseApi
import com.polar.sdk.api.errors.PolarInvalidArgument
import com.polar.sdk.api.model.PolarDeviceInfo
import com.polar.sdk.api.model.PolarExerciseEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.toList
import java.time.LocalDateTime
import java.util.UUID

/**
 * Block 3.8b — the **Polar-specific device layer**, added 2026-07-26 on the
 * user's decision to target the H10 specifically and use it to its full extent.
 *
 * ### Why this exists alongside the generic GATT client, not instead of it
 * `HrBle` (standard Heart Rate Service) and `PmdProtocol` (our own raw ECG/ACC
 * implementation) are **device-validated and working** — the Block 2 pass proved
 * them on hardware. The project's sequencing rule is that no block may regress an
 * existing feature, so live streaming keeps running on the proven path. This
 * class adds only what the standard cannot reach at all:
 *
 * | Capability | Why only the SDK can do it |
 * |---|---|
 * | Internal (phoneless) recording | Goes through PSFTP + protobuf, not GATT |
 * | Device clock set/read | Polar-proprietary; makes phoneless timestamps real |
 * | Firmware / hardware / serial | DIS strings the SDK already parses |
 * | Charging state | Not in the standard battery service |
 *
 * Once the phoneless path is validated on hardware, migrating live streaming here
 * too is a small follow-up — but doing both at once would put a validated path and
 * an unvalidated one in the same change, and a failure would be ambiguous.
 *
 * ### Threading
 * The SDK is ReactiveX-based. Everything is bridged to coroutines/Flow at this
 * boundary (`kotlinx-coroutines-rx3` for the Rx types, `suspend` for the rest) so
 * RxJava never appears anywhere else in the codebase. If we ever drop the SDK,
 * this file is the only thing that changes.
 */
object PolarH10 {

    private const val TAG = "PolarH10"

    /** What the SDK reports about the connected strap. Feeds the dataset
     *  datasheet (§7.5 wants firmware) and the report's provenance line. */
    data class DeviceInfo(
        val deviceId: String? = null,
        val name: String? = null,
        val firmware: String? = null,
        val hardware: String? = null,
        val manufacturer: String? = null,
        val modelNumber: String? = null,
        val serial: String? = null,
        val batteryPct: Int? = null,
        val charging: Boolean? = null,
        val connected: Boolean = false,
    )

    /** One recording sitting in the strap's memory. */
    data class StoredRecording(
        val path: String,
        val date: Long,
        val exerciseId: String,
        val entry: PolarExerciseEntry,
    )

    /** A fetched phoneless wear, converted out of SDK types. */
    data class FetchedRecording(
        val exerciseId: String,
        val startedMs: Long,
        val intervalSec: Int,
        /** HR in bpm, or R-R in ms — whichever the recording was started with. */
        val samples: List<Int>,
        val isRrSeries: Boolean,
    )

    private var api: PolarBleApi? = null
    private var deviceId: String? = null

    private val _info = MutableStateFlow(DeviceInfo())
    val info = _info.asStateFlow()

    private val _featuresReady = MutableStateFlow<Set<PolarBleApi.PolarBleSdkFeature>>(emptySet())
    val featuresReady = _featuresReady.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    /** True once the strap has told us the recording feature is usable. Asking
     *  before this is what produces the SDK's "feature not ready" errors. */
    val offlineRecordingReady: Boolean
        get() = PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_H10_EXERCISE_RECORDING in _featuresReady.value

    // ── lifecycle ───────────────────────────────────────────────────────────

    /**
     * Requests only the features we actually use. The SDK enables machinery per
     * feature, so asking for everything would negotiate services we never read —
     * on a device whose BLE connection is already carrying a 130 Hz ECG stream.
     */
    fun init(context: Context) {
        if (api != null) return
        val features = setOf(
            PolarBleApi.PolarBleSdkFeature.FEATURE_HR,
            PolarBleApi.PolarBleSdkFeature.FEATURE_DEVICE_INFO,
            PolarBleApi.PolarBleSdkFeature.FEATURE_BATTERY_INFO,
            PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_H10_EXERCISE_RECORDING,
            PolarBleApi.PolarBleSdkFeature.FEATURE_POLAR_DEVICE_TIME_SETUP,
        )
        val a = PolarBleApiDefaultImpl.defaultImplementation(context.applicationContext, features)
        a.setApiCallback(object : PolarBleApiCallback() {
            override fun deviceConnected(polarDeviceInfo: PolarDeviceInfo) {
                deviceId = polarDeviceInfo.deviceId
                _info.value = _info.value.copy(
                    deviceId = polarDeviceInfo.deviceId,
                    name = polarDeviceInfo.name,
                    connected = true,
                )
            }

            override fun deviceDisconnected(polarDeviceInfo: PolarDeviceInfo) {
                _info.value = _info.value.copy(connected = false)
                _featuresReady.value = emptySet()
            }

            override fun bleSdkFeatureReady(identifier: String, feature: PolarBleApi.PolarBleSdkFeature) {
                _featuresReady.value = _featuresReady.value + feature
            }

            override fun disInformationReceived(identifier: String, uuid: UUID, value: String) {
                // DIS characteristic UUIDs; the SDK hands them through raw.
                val short = uuid.toString().substring(4, 8).lowercase()
                _info.value = when (short) {
                    "2a26" -> _info.value.copy(firmware = value.trim())
                    "2a27" -> _info.value.copy(hardware = value.trim())
                    "2a29" -> _info.value.copy(manufacturer = value.trim())
                    "2a24" -> _info.value.copy(modelNumber = value.trim())
                    "2a25" -> _info.value.copy(serial = value.trim())
                    else -> _info.value
                }
            }

            /**
             * The SDK exposes DIS twice: once raw by characteristic UUID (above)
             * and once as a named key/value pair. This overload has no no-op
             * default, so it must be declared — and it is the more robust of the
             * two, since it survives the SDK changing how it parses the
             * characteristic. Both feed the same fields; whichever arrives wins.
             */
            override fun disInformationReceived(
                identifier: String,
                disInfo: com.polar.androidcommunications.api.ble.model.DisInfo,
            ) {
                val v = disInfo.value.trim()
                _info.value = when (disInfo.key.lowercase()) {
                    "firmware_revision", "fw", "firmware" -> _info.value.copy(firmware = v)
                    "hardware_revision", "hw", "hardware" -> _info.value.copy(hardware = v)
                    "manufacturer_name", "manufacturer" -> _info.value.copy(manufacturer = v)
                    "model_number", "model" -> _info.value.copy(modelNumber = v)
                    "serial_number", "serial" -> _info.value.copy(serial = v)
                    else -> _info.value
                }
            }

            override fun batteryLevelReceived(identifier: String, level: Int) {
                _info.value = _info.value.copy(batteryPct = level)
            }

            override fun batteryChargingStatusReceived(
                identifier: String,
                chargingStatus: com.polar.androidcommunications.api.ble.model.gatt.client.ChargeState,
            ) {
                _info.value = _info.value.copy(
                    charging = chargingStatus.name.contains("CHARGING", ignoreCase = true),
                )
            }

            // The SDK's abstract callback gives every member a no-op default
            // EXCEPT this one, so it has to be declared even though the H10 has
            // no thermometer.
            override fun htsNotificationReceived(
                identifier: String,
                data: com.polar.sdk.api.model.PolarHealthThermometerData,
            ) { /* not applicable to the H10 */ }
        })
        api = a
    }

    /** Connect by Polar device id (e.g. `1C3E5331`) or BT address. */
    fun connect(identifier: String) {
        val a = api ?: return
        runCatching { a.connectToDevice(identifier) }
            .onFailure {
                _error.value = if (it is PolarInvalidArgument) "Not a valid Polar device id: $identifier"
                else it.message
                Log.w(TAG, "connect failed", it)
            }
    }

    fun disconnect() {
        val id = deviceId ?: return
        runCatching { api?.disconnectFromDevice(id) }
    }

    fun shutDown() {
        runCatching { api?.shutDown() }
        api = null
        deviceId = null
        _info.value = DeviceInfo()
        _featuresReady.value = emptySet()
    }

    // ── phoneless wear: the strap records on its own ────────────────────────

    /**
     * Starts a recording in the strap's own memory. The strap keeps recording
     * with the phone out of range or switched off — that is the entire point.
     *
     * **R-R, not HR, by default.** The strap offers either; R-R is strictly more
     * information (HR is derivable from it) and it is the substrate every HRV
     * feature in stage 3.3 already consumes. Choosing HR would throw away the
     * beat-to-beat detail for no saving worth having.
     *
     * [exerciseId] is stamped with our own session UUID (the SDK allows 64
     * characters), so a wear fetched days later already knows which session it
     * belongs to instead of having to be matched by timestamp.
     *
     * **The strap holds ONE recording at a time** — starting a second silently
     * competes with the first, so callers must check [recordingStatus] first.
     */
    suspend fun startPhonelessRecording(
        sessionId: String,
        recordRr: Boolean = true,
        intervalSec: Int = 1,
    ): Result<Unit> {
        val a = api ?: return Result.failure(IllegalStateException("SDK not initialised"))
        val id = deviceId ?: return Result.failure(IllegalStateException("strap not connected"))
        if (!offlineRecordingReady) {
            return Result.failure(IllegalStateException("the strap has not reported recording as ready yet"))
        }
        return runCatching {
            a.startRecording(
                identifier = id,
                exerciseId = sessionId.take(64),
                interval = if (intervalSec >= 5) PolarH10OfflineExerciseApi.RecordingInterval.INTERVAL_5S
                else PolarH10OfflineExerciseApi.RecordingInterval.INTERVAL_1S,
                type = if (recordRr) PolarH10OfflineExerciseApi.SampleType.RR
                else PolarH10OfflineExerciseApi.SampleType.HR,
            )
        }.onFailure { _error.value = "Could not start the strap's own recording: ${it.message}" }
    }

    suspend fun stopPhonelessRecording(): Result<Unit> {
        val a = api ?: return Result.failure(IllegalStateException("SDK not initialised"))
        val id = deviceId ?: return Result.failure(IllegalStateException("strap not connected"))
        return runCatching { a.stopRecording(id) }
            .onFailure { _error.value = "Could not stop the strap's recording: ${it.message}" }
    }

    /** `(recording?, exerciseId)` straight from the strap — the only source of
     *  truth, since a recording survives app restarts and battery changes. */
    suspend fun recordingStatus(): Pair<Boolean, String>? {
        val a = api ?: return null
        val id = deviceId ?: return null
        // The SDK returns androidx.core.util.Pair here (not kotlin.Pair) — convert
        // at the boundary so no SDK type escapes this file.
        return runCatching {
            val p = a.requestRecordingStatus(id)
            Pair(p.first ?: false, p.second ?: "")
        }.getOrNull()
    }

    suspend fun listRecordings(): List<StoredRecording> {
        val a = api ?: return emptyList()
        val id = deviceId ?: return emptyList()
        return runCatching {
            a.listExercises(id).toList().map {
                StoredRecording(
                    path = it.path,
                    // date is a LocalDateTime in the strap's own clock — which is
                    // exactly why syncClock() matters before a phoneless wear.
                    date = it.date.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                    exerciseId = it.identifier,
                    entry = it,
                )
            }
        }.getOrElse {
            _error.value = "Could not list the strap's recordings: ${it.message}"
            emptyList()
        }
    }

    /**
     * Pulls one recording off the strap. Returns null rather than throwing so a
     * corrupt or half-written recording cannot take down the import pass.
     */
    suspend fun fetchRecording(rec: StoredRecording, recordedRr: Boolean = true): FetchedRecording? {
        val a = api ?: return null
        val id = deviceId ?: return null
        return runCatching {
            val data = a.fetchExercise(id, rec.entry)
            FetchedRecording(
                exerciseId = rec.exerciseId,
                startedMs = rec.date,
                intervalSec = data.recordingInterval,
                samples = data.hrSamples,
                isRrSeries = recordedRr,
            )
        }.getOrElse {
            _error.value = "Could not read the recording off the strap: ${it.message}"
            null
        }
    }

    /** Frees the strap's memory. Only ever called AFTER a successful import —
     *  the strap holds one recording, so deleting early loses the wear entirely. */
    suspend fun removeRecording(rec: StoredRecording): Boolean {
        val a = api ?: return false
        val id = deviceId ?: return false
        return runCatching { a.removeExercise(id, rec.entry); true }.getOrDefault(false)
    }

    // ── device clock ────────────────────────────────────────────────────────

    /**
     * Aligns the strap's clock with the phone's.
     *
     * This is what makes a phoneless wear trustworthy: the recording is stamped
     * by the *strap*, so if its clock has drifted, every sample lands at the
     * wrong time of day — and the whole nocturnal/daytime split, the day/night
     * shading and any correlation with a symptom diary quietly become wrong.
     * Cheap to do, and it should be done before every phoneless wear rather than
     * once at pairing.
     */
    suspend fun syncClock(): Result<Unit> {
        val a = api ?: return Result.failure(IllegalStateException("SDK not initialised"))
        val id = deviceId ?: return Result.failure(IllegalStateException("strap not connected"))
        return runCatching { a.setLocalTime(id, LocalDateTime.now()) }
            .onFailure { _error.value = "Could not set the strap's clock: ${it.message}" }
    }

    /** Reads the strap's clock back — the drift itself is worth showing, because
     *  it tells the researcher how much to trust an unsynced past recording. */
    suspend fun readClockDriftMs(): Long? {
        val a = api ?: return null
        val id = deviceId ?: return null
        return runCatching {
            val strap = a.getLocalTime(id)
            java.time.Duration.between(LocalDateTime.now(), strap).toMillis()
        }.getOrNull()
    }
}
