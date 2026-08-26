package com.hridpindo.app.data.ble

import android.annotation.SuppressLint
import android.companion.CompanionDeviceService
import android.os.Build
import android.util.Log
import androidx.annotation.RequiresApi

/**
 * The system binds this when the associated strap comes into range, and unbinds
 * it when the strap goes away — **including when our process was not running**.
 * It is the entry point for the whole automatic path (see [StrapPresence] for
 * why this framework and not our own scanning).
 *
 * Deliberately thin. All policy lives in [AutoWear]; this class only translates
 * two different platform callbacks into one pair of calls, because the API is
 * mid-migration:
 *
 * | API | appeared / disappeared |
 * |---|---|
 * | 31–35 | `onDeviceAppeared(String)` / `onDeviceDisappeared(String)` — deprecated but the only option |
 * | 36+ | `onDevicePresenceEvent(DevicePresenceEvent)` |
 *
 * On 36+ the platform may call **both** families; [AutoWear] is idempotent for
 * exactly that reason, and a duplicate "appeared" must never start a second
 * recording.
 */
class StrapPresenceService : CompanionDeviceService() {

    @Deprecated("Replaced by onDevicePresenceEvent on API 36+; still the only callback on 31-35")
    override fun onDeviceAppeared(address: String) {
        Log.i(TAG, "strap appeared: $address")
        AutoWear.onStrapAppeared(applicationContext, address)
    }

    @Deprecated("Replaced by onDevicePresenceEvent on API 36+; still the only callback on 31-35")
    override fun onDeviceDisappeared(address: String) {
        Log.i(TAG, "strap disappeared: $address")
        AutoWear.onStrapDisappeared(applicationContext, address)
    }

    @RequiresApi(36)
    @SuppressLint("MissingPermission")
    override fun onDevicePresenceEvent(event: android.companion.DevicePresenceEvent) {
        if (Build.VERSION.SDK_INT < 36) return
        val address = event.associationId.let { id ->
            runCatching {
                StrapPresence.manager(applicationContext)
                    ?.myAssociations?.firstOrNull { it.id == id }
                    ?.deviceMacAddress?.toString()
            }.getOrNull()
        } ?: return

        when (event.event) {
            android.companion.DevicePresenceEvent.EVENT_BLE_APPEARED,
            android.companion.DevicePresenceEvent.EVENT_BT_CONNECTED,
            -> {
                Log.i(TAG, "strap appeared (event): $address")
                AutoWear.onStrapAppeared(applicationContext, address)
            }
            android.companion.DevicePresenceEvent.EVENT_BLE_DISAPPEARED,
            android.companion.DevicePresenceEvent.EVENT_BT_DISCONNECTED,
            -> {
                Log.i(TAG, "strap disappeared (event): $address")
                AutoWear.onStrapDisappeared(applicationContext, address)
            }
        }
    }

    private companion object {
        const val TAG = "StrapPresence"
    }
}
