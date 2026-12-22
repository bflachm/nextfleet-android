// SPDX-FileCopyrightText: 2026 Beat
// SPDX-License-Identifier: GPL-3.0-or-later

package nextfleet.android

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.IntentCompat
import java.time.Instant

/** Das Bluetooth des Autos verbindet oder trennt sich. Android weckt die App dafür auch, wenn sie geschlossen ist. */
class CarReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val connected = when (intent.action) {
            BluetoothDevice.ACTION_ACL_CONNECTED -> true
            BluetoothDevice.ACTION_ACL_DISCONNECTED -> false
            else -> return
        }
        val device = IntentCompat.getParcelableExtra(intent, BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java) ?: return
        val app = context.applicationContext as NextFleetApp
        val event = app.repository.state.value.carEvent(device.address, connected) ?: return
        if (event.prompt == null) CarNotice.cancel(app, event.vehicle.uuid)
        else CarNotice.show(app, app.texts, event.vehicle, event.prompt)
    }
}

data class PairedDevice(val address: String, val name: String)

object Car {
    val PERMISSIONS: Array<String> = listOfNotNull(
        Manifest.permission.BLUETOOTH_CONNECT.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.S },
        Manifest.permission.POST_NOTIFICATIONS.takeIf { Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU },
    ).toTypedArray()

    fun present(context: Context) = context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH)

    fun allowed(context: Context) =
        PERMISSIONS.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } &&
            context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    /** Leer, solange Bluetooth ausgeschaltet ist. */
    @SuppressLint("MissingPermission") // nur nach allowed() aufgerufen
    fun paired(context: Context): List<PairedDevice> =
        context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .map { PairedDevice(it.address, it.name ?: it.address) }
            .sortedBy { it.name.lowercase() }
}

/** Je Fahrzeug höchstens eine Mitteilung: Die neuere ersetzt die ältere. */
object CarNotice {
    private const val CHANNEL = "car"
    private const val ID = 1
    private const val VEHICLE = "vehicle"
    private const val PROMPT = "prompt"
    private const val AT = "at"

    fun show(context: Context, texts: Texts, vehicle: Vehicle, prompt: Prompt) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, texts(R.string.car_channel), NotificationManager.IMPORTANCE_HIGH))
        val open = Intent(context, MainActivity::class.java)
            .setAction("${prompt.name}:${vehicle.uuid}") // unterscheidet die PendingIntents
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(VEHICLE, vehicle.uuid).putExtra(PROMPT, prompt.name).putExtra(AT, Instant.now().epochSecond)
        val start = prompt == Prompt.START
        val notification = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_car)
            .setContentTitle(texts(if (start) R.string.car_start_title else R.string.car_end_title))
            .setContentText(texts(if (start) R.string.car_start_text else R.string.car_end_text, vehicle.title))
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setShowWhen(true)
            .build()
        manager.notify(vehicle.uuid, ID, notification)
    }

    fun cancel(context: Context, vehicleUuid: String) =
        context.getSystemService(NotificationManager::class.java).cancel(vehicleUuid, ID)

    fun cancelAll(context: Context) = context.getSystemService(NotificationManager::class.java).cancelAll()

    /** Die Mitteilung, mit der die App geöffnet wurde, sonst `null`. */
    fun read(intent: Intent): Notice? {
        val vehicle = intent.getStringExtra(VEHICLE) ?: return null
        val prompt = Prompt.entries.find { it.name == intent.getStringExtra(PROMPT) } ?: return null
        return Notice(vehicle, prompt, intent.getLongExtra(AT, 0).takeIf { it > 0 } ?: return null)
    }
}
