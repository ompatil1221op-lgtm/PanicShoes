package com.panicshoes.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelUuid
import android.telecom.TelecomManager
import android.telephony.SmsManager
import java.util.Locale
import java.util.UUID

@SuppressLint("MissingPermission")
class PanicService : Service() {

    companion object {
        const val ACTION_STATUS = "com.panicshoes.app.STATUS"
        const val ACTION_CANCEL = "com.panicshoes.app.CANCEL"
        const val EXTRA_COUNTDOWN = "countdown"

        val SERVICE_UUID: UUID = UUID.fromString("4fafc201-1fb5-459e-8fcc-c5c9c331914b")
        val CHAR_UUID: UUID = UUID.fromString("beb5483e-36e1-4688-b7f5-ea07361b26a8")
        val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")

        const val FG_CHANNEL = "panic_service"
        const val ALERT_CHANNEL = "panic_alert"
        const val FG_ID = 1
        const val ALERT_ID = 2
        const val COUNTDOWN_SECONDS = 5
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var nm: NotificationManager
    private var adapter: BluetoothAdapter? = null
    private var gatt: BluetoothGatt? = null
    private var scanning = false

    // latest data from the shoe's GPS
    private var espFix = false
    private var espLat = 0.0
    private var espLon = 0.0

    // countdown state
    private var counting = false
    private var remaining = 0
    private var shownCountdown = -1

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(FG_CHANNEL, "Panic Shoes service", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(ALERT_CHANNEL, "Panic alert", NotificationManager.IMPORTANCE_HIGH))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground(Prefs.state(this))
        if (intent?.action == ACTION_CANCEL) {
            cancelCountdown()
        } else {
            startBle()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        try { gatt?.close() } catch (_: Exception) {}
        super.onDestroy()
    }

    // ---------------------------------------------------------------- notifications

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
    )

    private fun fgNotification(text: String): Notification =
        Notification.Builder(this, FG_CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle("Panic Shoes")
            .setContentText(text)
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .build()

    private fun goForeground(text: String) {
        val n = fgNotification(text)
        try {
            startForeground(
                FG_ID, n,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } catch (e: Exception) {
            startForeground(FG_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        }
    }

    private fun showAlertNotification(sec: Int) {
        val cancelPi = PendingIntent.getService(
            this, 1,
            Intent(this, PanicService::class.java).setAction(ACTION_CANCEL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val action = Notification.Action.Builder(
            Icon.createWithResource(this, android.R.drawable.ic_menu_close_clear_cancel), "CANCEL", cancelPi
        ).build()
        val n = Notification.Builder(this, ALERT_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("PANIC ALERT")
            .setContentText("Calling in $sec s - tap CANCEL to stop")
            .setCategory(Notification.CATEGORY_ALARM)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setContentIntent(openAppIntent())
            .addAction(action)
            .build()
        nm.notify(ALERT_ID, n)
    }

    private fun publish(state: String) {
        Prefs.setState(this, state)
        nm.notify(FG_ID, fgNotification(state))
        broadcast()
    }

    private fun broadcast() {
        sendBroadcast(
            Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_COUNTDOWN, shownCountdown)
        )
    }

    // ---------------------------------------------------------------- BLE

    private fun startBle() {
        adapter = getSystemService(BluetoothManager::class.java).adapter
        val a = adapter
        if (a == null || !a.isEnabled) {
            publish("Bluetooth is OFF - turn it on")
            main.postDelayed({ startBle() }, 3000)
            return
        }
        if (gatt != null || scanning) return
        startScan()
    }

    private fun startScan() {
        val scanner = adapter?.bluetoothLeScanner ?: return
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid(SERVICE_UUID)).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        scanning = true
        publish("Searching for shoe...")
        try {
            scanner.startScan(listOf(filter), settings, scanCallback)
        } catch (e: Exception) {
            scanning = false
            publish("Scan error: ${e.message}")
            main.postDelayed({ startBle() }, 3000)
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (!scanning) return
            scanning = false
            try { adapter?.bluetoothLeScanner?.stopScan(this) } catch (_: Exception) {}
            main.post {
                publish("Connecting to shoe...")
                gatt = result.device.connectGatt(this@PanicService, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            scanning = false
            main.post {
                publish("Scan failed ($errorCode), retrying...")
                main.postDelayed({ startBle() }, 3000)
            }
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.requestMtu(185)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                try { g.close() } catch (_: Exception) {}
                main.post {
                    gatt = null
                    publish("Shoe disconnected - searching...")
                    main.postDelayed({ startBle() }, 2000)
                }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            g.discoverServices()
        }

        @Suppress("DEPRECATION")
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val ch = g.getService(SERVICE_UUID)?.getCharacteristic(CHAR_UUID)
            if (ch == null) {
                g.disconnect()
                return
            }
            g.setCharacteristicNotification(ch, true)
            val d = ch.getDescriptor(CCCD_UUID)
            if (Build.VERSION.SDK_INT >= 33) {
                g.writeDescriptor(d, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
            } else {
                d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                g.writeDescriptor(d)
            }
        }

        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) {
            main.post { publish("Connected to shoe") }
        }

        // Android 13+
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic, value: ByteArray) {
            val s = String(value)
            main.post { handleMessage(s) }
        }

        // Android 12 and below
        @Deprecated("Deprecated in Java")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, ch: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) {
                val s = String(ch.value ?: return)
                main.post { handleMessage(s) }
            }
        }
    }

    // Message format from ESP32:  T,lat,lon,fix   (trigger)   or   G,lat,lon,fix   (periodic GPS)
    private fun handleMessage(msg: String) {
        val p = msg.trim().split(",")
        if (p.size < 4) return
        val type = p[0]
        val lat = p[1].toDoubleOrNull() ?: 0.0
        val lon = p[2].toDoubleOrNull() ?: 0.0
        val fix = p[3] == "1"

        espFix = fix
        if (fix) {
            espLat = lat
            espLon = lon
            Prefs.saveLocation(this, lat, lon, "Shoe GPS")
            broadcast()
        }
        if (type == "T") startCountdown()
    }

    // ---------------------------------------------------------------- alert flow

    private fun startCountdown() {
        if (counting) return
        if (Prefs.number(this).isBlank()) {
            publish("Trigger received but NO emergency number is saved!")
            return
        }
        counting = true
        remaining = COUNTDOWN_SECONDS
        main.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            if (!counting) return
            if (remaining <= 0) {
                fire()
                return
            }
            shownCountdown = remaining
            showAlertNotification(remaining)
            broadcast()
            remaining--
            main.postDelayed(this, 1000)
        }
    }

    private fun cancelCountdown() {
        if (!counting) return
        counting = false
        main.removeCallbacks(tick)
        shownCountdown = -1
        nm.cancel(ALERT_ID)
        publish("Alert cancelled")
    }

    private fun fire() {
        counting = false
        shownCountdown = -1
        nm.cancel(ALERT_ID)
        val number = Prefs.number(this)
        publish("ALERT SENT - calling $number")

        placeCall(number)

        resolveLocation { lat, lon, src ->
            val text = if (lat != null && lon != null) {
                Prefs.saveLocation(this, lat, lon, src)
                String.format(
                    Locale.US,
                    "EMERGENCY! I pressed my Panic Shoes alert and need help. My location: https://maps.google.com/?q=%.6f,%.6f",
                    lat, lon
                )
            } else {
                "EMERGENCY! I pressed my Panic Shoes alert and need help. Location is unavailable, please call me."
            }
            sendSms(number, text)
            publish("Alert sent: call + SMS to $number")
        }
    }

    private fun placeCall(number: String) {
        if (checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) return
        val uri = Uri.fromParts("tel", number, null)
        try {
            getSystemService(TelecomManager::class.java).placeCall(uri, Bundle())
        } catch (e: Exception) {
            try {
                startActivity(Intent(Intent.ACTION_CALL, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e2: Exception) {
                publish("Call failed: ${e2.message}")
            }
        }
    }

    private fun sendSms(number: String, text: String) {
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) return
        try {
            val sm = getSystemService(SmsManager::class.java)
            sm.sendMultipartTextMessage(number, null, sm.divideMessage(text), null, null)
        } catch (e: Exception) {
            publish("SMS failed: ${e.message}")
        }
    }

    // ---------------------------------------------------------------- location

    private fun resolveLocation(cb: (Double?, Double?, String) -> Unit) {
        if (espFix) {
            cb(espLat, espLon, "Shoe GPS")
            return
        }
        phoneLocation { loc ->
            if (loc != null) cb(loc.latitude, loc.longitude, "Phone GPS") else cb(null, null, "")
        }
    }

    private fun phoneLocation(cb: (Location?) -> Unit) {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            cb(null)
            return
        }
        val lm = getSystemService(LocationManager::class.java)
        var done = false
        fun finish(l: Location?) {
            if (done) return
            done = true
            cb(l ?: lastKnown(lm))
        }
        val provider = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> {
                finish(null)
                return
            }
        }
        val cancel = CancellationSignal()
        main.postDelayed({ cancel.cancel(); finish(null) }, 8000)
        try {
            lm.getCurrentLocation(provider, cancel, mainExecutor) { finish(it) }
        } catch (e: Exception) {
            finish(null)
        }
    }

    private fun lastKnown(lm: LocationManager): Location? {
        var best: Location? = null
        for (p in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)) {
            try {
                val l = lm.getLastKnownLocation(p) ?: continue
                if (best == null || l.time > best.time) best = l
            } catch (_: Exception) {}
        }
        return best
    }
}
