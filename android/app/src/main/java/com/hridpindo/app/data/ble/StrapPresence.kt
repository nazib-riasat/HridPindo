package com.hridpindo.app.data.ble

import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.le.ScanFilter
import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothLeDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import android.os.Build
import android.util.Log
import java.util.concurrent.Executor
import java.util.regex.Pattern

/**
 * Making the strap start everything by itself (Block 3.11).
 *
 * ### The problem
 * A Polar H10 powers up when it meets skin and goes quiet when it comes off, so
 * **putting the strap on is already an event the phone could act on** — we were
 * simply not listening. Everything the patient did afterwards (open the app,
 * find the screen, scan, connect, press start) was ceremony around a signal that
 * had already fired.
 *
 * ### Why CompanionDeviceManager and not our own scan
 * `HrBle.startScan()` only runs while our process is alive, and the process is
 * exactly what Android kills. A plain background scan cannot fix that: since
 * Android 12 an app in the background may not start a foreground service, so
 * even if we noticed the strap we could not legally hold the BLE link.
 *
 * The Companion Device framework is built for precisely this. After a one-time
 * association the **system** watches for the device and binds
 * [StrapPresenceService] when it comes into range — *"the app doesn't need to
 * remain running in order to receive its callbacks"* — and the association
 * carries `REQUEST_COMPANION_START_FOREGROUND_SERVICES_FROM_BACKGROUND`, which
 * is the exemption that makes starting [HrForegroundService] from that callback
 * lawful rather than a crash on Android 12+.
 *
 * It is also a better privacy posture, not just a better mechanism: an
 * association scopes us to **one** device the patient chose from a system dialog,
 * instead of asking for a general Bluetooth-scan permission that can see every
 * device around them. `ACCESS_FINE_LOCATION` is not required at all.
 *
 * ### The API is mid-migration and this file straddles it
 * `startObservingDevicePresence(String)` and
 * `CompanionDeviceService.onDeviceAppeared()` are **deprecated** in favour of
 * `startObservingDevicePresence(ObservingDevicePresenceRequest)` and
 * `onDevicePresenceEvent(DevicePresenceEvent)` — but the replacements only exist on API
 * **36+**, and this app's `minSdk` is 31. Both paths are therefore implemented
 * and chosen at runtime. Do not delete the deprecated branch until `minSdk`
 * reaches 36; on a 31–35 device it is the only one that exists.
 *
 * ### What this does NOT change
 * Consent still gates recording, and it still fails closed — see [AutoWear].
 * Waking up is not permission to record.
 */
object StrapPresence {

    private const val TAG = "StrapPresence"

    /** Polar straps advertise as `Polar H10 <serial>`. Kept broad on purpose: the
     *  patient still picks the exact device from the system dialog, and a filter
     *  too narrow would show them an empty chooser and no way forward. */
    private val NAME_PATTERN: Pattern = Pattern.compile("Polar.*")

    fun manager(context: Context): CompanionDeviceManager? =
        context.getSystemService(CompanionDeviceManager::class.java)

    /** Addresses already associated with this app. */
    fun associatedAddresses(context: Context): List<String> = runCatching {
        val cdm = manager(context) ?: return emptyList()
        if (Build.VERSION.SDK_INT >= 33) {
            cdm.myAssociations.mapNotNull { it.deviceMacAddress?.toString()?.uppercase() }
        } else {
            @Suppress("DEPRECATION")
            cdm.associations.map { it.uppercase() }
        }
    }.getOrElse {
        Log.w(TAG, "could not read associations", it)
        emptyList()
    }

    fun isAssociated(context: Context, address: String?): Boolean {
        if (address.isNullOrBlank()) return false
        return associatedAddresses(context).contains(address.uppercase())
    }

    /**
     * Launches the system's device chooser. The caller starts [IntentSender] with
     * `startIntentSenderForResult` and, on OK, calls [onChosen] with the address.
     *
     * We deliberately do not pre-select the strap the patient already paired with
     * in-app: the association is a *permission grant*, and a permission the user
     * did not visibly choose is not one they gave.
     */
    fun requestAssociation(
        context: Context,
        executor: Executor,
        onLaunch: (IntentSender) -> Unit,
        onFailure: (CharSequence?) -> Unit,
    ) {
        val cdm = manager(context)
        if (cdm == null) { onFailure("This phone has no companion-device support"); return }

        val filter = BluetoothLeDeviceFilter.Builder()
            .setScanFilter(ScanFilter.Builder().build())
            .setNamePattern(NAME_PATTERN)
            .build()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(filter)
            .setSingleDevice(false)
            .build()

        if (Build.VERSION.SDK_INT >= 33) {
            cdm.associate(request, executor, object : CompanionDeviceManager.Callback() {
                override fun onAssociationPending(intentSender: IntentSender) = onLaunch(intentSender)
                override fun onAssociationCreated(associationInfo: AssociationInfo) {
                    // The chooser result also arrives via onActivityResult; this
                    // callback is the 33+ path and starting observation twice is
                    // harmless (the platform de-duplicates by address).
                    associationInfo.deviceMacAddress?.toString()?.let { startObserving(context, it) }
                }
                override fun onFailure(errorMessage: CharSequence?) = onFailure(errorMessage)
            })
        } else {
            @Suppress("DEPRECATION")
            cdm.associate(request, object : CompanionDeviceManager.Callback() {
                @Deprecated("Pre-33 chooser callback")
                override fun onDeviceFound(chooserLauncher: IntentSender) = onLaunch(chooserLauncher)
                override fun onFailure(error: CharSequence?) = onFailure(error)
            }, null)
        }
    }

    /**
     * Ask the system to watch for [address] and bind [StrapPresenceService] when
     * it appears. Idempotent, and safe to call on every app start — which is what
     * [reRegisterAll] does after a reboot, because observation does **not**
     * survive one even though the association does. A patient who restarts their
     * phone and silently stops being monitored would have no way of knowing.
     */
    @SuppressLint("MissingPermission")
    fun startObserving(context: Context, address: String): Boolean = runCatching {
        val cdm = manager(context) ?: return false
        if (!isAssociated(context, address)) {
            Log.w(TAG, "not associated with $address — cannot observe presence")
            return false
        }
        if (Build.VERSION.SDK_INT >= 36) {
            val request = android.companion.ObservingDevicePresenceRequest.Builder()
                .setAssociationId(associationIdFor(cdm, address) ?: return false)
                .build()
            cdm.startObservingDevicePresence(request)
        } else {
            @Suppress("DEPRECATION")
            cdm.startObservingDevicePresence(address)
        }
        Log.i(TAG, "observing presence of $address")
        true
    }.getOrElse {
        Log.w(TAG, "could not start observing $address", it)
        false
    }

    @SuppressLint("MissingPermission")
    fun stopObserving(context: Context, address: String) {
        runCatching {
            val cdm = manager(context) ?: return
            if (Build.VERSION.SDK_INT >= 36) {
                val id = associationIdFor(cdm, address) ?: return
                cdm.stopObservingDevicePresence(
                    android.companion.ObservingDevicePresenceRequest.Builder()
                        .setAssociationId(id).build(),
                )
            } else {
                @Suppress("DEPRECATION")
                cdm.stopObservingDevicePresence(address)
            }
        }.onFailure { Log.w(TAG, "could not stop observing $address", it) }
    }

    private fun associationIdFor(cdm: CompanionDeviceManager, address: String): Int? =
        if (Build.VERSION.SDK_INT >= 33) {
            cdm.myAssociations.firstOrNull {
                it.deviceMacAddress?.toString().equals(address, ignoreCase = true)
            }?.id
        } else {
            null
        }

    /** Re-arm every association. Called from app start and from BOOT_COMPLETED. */
    fun reRegisterAll(context: Context): Int {
        val addrs = associatedAddresses(context)
        var n = 0
        for (a in addrs) if (startObserving(context, a)) n++
        if (addrs.isNotEmpty()) Log.i(TAG, "re-registered presence observation for $n/${addrs.size}")
        return n
    }

    /** Disassociate — the patient's off switch for the whole automatic path. */
    fun forget(context: Context, address: String) {
        runCatching {
            stopObserving(context, address)
            val cdm = manager(context) ?: return
            if (Build.VERSION.SDK_INT >= 33) {
                cdm.myAssociations
                    .firstOrNull { it.deviceMacAddress?.toString().equals(address, ignoreCase = true) }
                    ?.let { cdm.disassociate(it.id) }
            } else {
                @Suppress("DEPRECATION")
                cdm.disassociate(address)
            }
        }.onFailure { Log.w(TAG, "could not forget $address", it) }
    }

    /** Result code plumbing for the chooser, kept here so callers do not repeat it. */
    const val REQUEST_CODE = 0xC0DE

    @Suppress("DEPRECATION")
    fun addressFromChooserResult(data: android.content.Intent?): String? {
        val extra = data?.getParcelableExtra<android.os.Parcelable>(
            CompanionDeviceManager.EXTRA_ASSOCIATION,
        )
        (extra as? AssociationInfo)?.deviceMacAddress?.toString()?.let { return it }
        val device = data?.getParcelableExtra<android.bluetooth.BluetoothDevice>(
            CompanionDeviceManager.EXTRA_DEVICE,
        )
        return device?.address
    }

    fun launchChooser(activity: Activity, sender: IntentSender) {
        activity.startIntentSenderForResult(sender, REQUEST_CODE, null, 0, 0, 0)
    }
}
