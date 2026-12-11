package com.panicshoes.app

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var tvConn: TextView
    private lateinit var tvLoc: TextView
    private lateinit var tvSaved: TextView
    private lateinit var tvCountdown: TextView
    private lateinit var etNumber: EditText
    private lateinit var sectionAlert: LinearLayout
    private lateinit var sectionSetup: LinearLayout

    private var countdown = -1

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            countdown = i?.getIntExtra(PanicService.EXTRA_COUNTDOWN, -1) ?: -1
            refresh()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvConn = findViewById(R.id.tvConn)
        tvLoc = findViewById(R.id.tvLoc)
        tvSaved = findViewById(R.id.tvSaved)
        tvCountdown = findViewById(R.id.tvCountdown)
        etNumber = findViewById(R.id.etNumber)
        sectionAlert = findViewById(R.id.sectionAlert)
        sectionSetup = findViewById(R.id.sectionSetup)

        etNumber.setText(Prefs.number(this))

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val n = etNumber.text.toString().trim().replace(" ", "")
            if (n.length < 3) {
                Toast.makeText(this, "Enter a valid number", Toast.LENGTH_SHORT).show()
            } else {
                Prefs.setNumber(this, n) // replaces any previously saved number
                Toast.makeText(this, "Number saved", Toast.LENGTH_SHORT).show()
                refresh()
            }
        }

        findViewById<Button>(R.id.btnCancel).setOnClickListener {
            startService(Intent(this, PanicService::class.java).setAction(PanicService.ACTION_CANCEL))
        }

        findViewById<Button>(R.id.btnPerms).setOnClickListener {
            requestPermissions(requiredPerms(), 1)
        }

        findViewById<Button>(R.id.btnBattery).setOnClickListener {
            try {
                startActivity(
                    Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS)
                        .setData(Uri.parse("package:$packageName"))
                )
            } catch (e: Exception) {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            }
        }

        tvLoc.setOnClickListener {
            val ll = Prefs.lastLatLon(this) ?: return@setOnClickListener
            val url = String.format(java.util.Locale.US, "https://maps.google.com/?q=%.6f,%.6f", ll.first, ll.second)
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        }

        if (!hasAllPerms()) requestPermissions(requiredPerms(), 1)
    }

    override fun onResume() {
        super.onResume()
        val f = IntentFilter(PanicService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(receiver, f, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(receiver, f)
        }
        refresh()
        startPanicService()
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(receiver)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
        startPanicService()
    }

    private fun requiredPerms(): Array<String> {
        val l = mutableListOf(
            Manifest.permission.BLUETOOTH_SCAN,
            Manifest.permission.BLUETOOTH_CONNECT,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.SEND_SMS,
            Manifest.permission.CALL_PHONE
        )
        if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
        return l.toTypedArray()
    }

    private fun hasAllPerms(): Boolean =
        requiredPerms().all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    private fun batteryOk(): Boolean =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    private fun startPanicService() {
        if (!hasAllPerms()) return
        val adapter = getSystemService(BluetoothManager::class.java).adapter
        if (adapter != null && !adapter.isEnabled) {
            startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        }
        startForegroundService(Intent(this, PanicService::class.java))
    }

    private fun refresh() {
        tvConn.text = if (hasAllPerms()) Prefs.state(this) else "Permissions needed - tap step 1 below"
        tvLoc.text = Prefs.lastLocationText(this)
        val saved = Prefs.number(this)
        tvSaved.text = if (saved.isBlank()) "No number saved yet" else "Saved: $saved"

        if (countdown >= 0) {
            sectionAlert.visibility = View.VISIBLE
            tvCountdown.text = "Calling in $countdown s..."
        } else {
            sectionAlert.visibility = View.GONE
        }

        sectionSetup.visibility = if (hasAllPerms() && batteryOk()) View.GONE else View.VISIBLE
    }
}
