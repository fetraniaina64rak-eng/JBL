package com.example.duoenceintes

import android.Manifest
import android.app.Activity
import android.bluetooth.BluetoothA2dp
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.PI
import kotlin.math.sin

class MainActivity : Activity() {

    private var adapter: BluetoothAdapter? = null
    private var a2dp: BluetoothA2dp? = null
    private lateinit var audio: AudioManager
    private lateinit var listLayout: LinearLayout
    private lateinit var info: TextView
    private lateinit var volLabel: TextView
    private lateinit var volBar: SeekBar
    private lateinit var toneButton: Button
    private val selected = linkedSetOf<String>()
    private var stereoMode = true
    @Volatile private var playing = false
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) = refresh()
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun hasPerm() = Build.VERSION.SDK_INT < 31 ||
        checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        @Suppress("DEPRECATION")
        adapter = BluetoothAdapter.getDefaultAdapter()
        volumeControlStream = AudioManager.STREAM_MUSIC
        buildUi()
        if (hasPerm()) initBluetooth() else requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 1)
    }

    override fun onRequestPermissionsResult(code: Int, p: Array<out String>, r: IntArray) {
        super.onRequestPermissionsResult(code, p, r)
        if (hasPerm()) initBluetooth() else info.text = "Permission Bluetooth refusée. Autorisez-la dans les réglages de l'application."
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        fun title(t: String) = TextView(this).apply {
            text = t; textSize = 18f; setTypeface(null, Typeface.BOLD); setPadding(0, dp(16), 0, dp(6))
        }

        root.addView(TextView(this).apply { text = "Duo Enceintes"; textSize = 26f; setTypeface(null, Typeface.BOLD) })
        info = TextView(this).apply { textSize = 14f }
        root.addView(info)

        root.addView(title("1. Enceintes détectées"))
        listLayout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(listLayout)

        root.addView(Button(this).apply {
            text = "Connecter les deux enceintes"
            setOnClickListener { connectSelected() }
        })
        root.addView(Button(this).apply {
            text = "Ouvrir les réglages Bluetooth"
            setOnClickListener { startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
        })
        root.addView(Button(this).apply {
            text = "Actualiser"
            setOnClickListener { refresh() }
        })

        root.addView(title("2. Volume"))
        volLabel = TextView(this)
        root.addView(volLabel)
        volBar = SeekBar(this).apply {
            max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
            progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) audio.setStreamVolume(AudioManager.STREAM_MUSIC, p, 0)
                    updateVolLabel()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        root.addView(volBar)
        updateVolLabel()

        root.addView(title("3. Test du son"))
        val mode = Button(this)
        fun modeText() { mode.text = if (stereoMode) "Mode : Stéréo (gauche puis droite)" else "Mode : Mono (même son partout)" }
        modeText()
        mode.setOnClickListener { stereoMode = !stereoMode; modeText() }
        root.addView(mode)
        toneButton = Button(this).apply {
            text = "▶ Lancer le son de test"
            setOnClickListener { if (playing) stopTone() else startTone() }
        }
        root.addView(toneButton)

        root.addView(TextView(this).apply {
            textSize = 12f
            setPadding(0, dp(16), 0, 0)
            text = "Remarque : Android 8 ne permet normalement d'envoyer le son qu'à UNE enceinte Bluetooth à la fois. " +
                "Pour deux enceintes en même temps, utilisez la fonction « Dual Audio » de votre téléphone (Samsung), " +
                "ou le mode « Party / TWS / Stéréo » de vos enceintes si elles sont de la même marque."
        })

        setContentView(ScrollView(this).apply {
            addView(root, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        })
    }

    private fun updateVolLabel() {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        volLabel.text = "Volume : ${audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max} %"
    }

    private fun initBluetooth() {
        adapter?.getProfileProxy(this, object : BluetoothProfile.ServiceListener {
            override fun onServiceConnected(profile: Int, proxy: BluetoothProfile) {
                a2dp = proxy as BluetoothA2dp
                refresh()
            }
            override fun onServiceDisconnected(profile: Int) { a2dp = null }
        }, BluetoothProfile.A2DP)
        registerReceivers()
        refresh()
    }

    private fun registerReceivers() {
        if (registered) return
        val f = IntentFilter().apply {
            addAction(BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
        }
        registerReceiver(receiver, f)
        registered = true
    }

    private fun isAudio(d: BluetoothDevice) =
        d.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO

    private fun refresh() {
        if (!::listLayout.isInitialized) return
        listLayout.removeAllViews()
        val ad = adapter
        if (ad == null) { info.text = "Bluetooth indisponible sur cet appareil."; return }
        if (!ad.isEnabled) { info.text = "Bluetooth désactivé. Activez-le puis appuyez sur Actualiser."; return }
        if (!hasPerm()) return

        val devices = ad.bondedDevices.filter { isAudio(it) }
        info.text = when {
            devices.isEmpty() -> "Aucune enceinte jumelée. Jumelez-les d'abord dans les réglages Bluetooth."
            devices.size == 1 -> "1 enceinte détectée (il en faut deux)."
            else -> "${devices.size} enceintes détectées. Cochez les deux à utiliser."
        }
        if (selected.isEmpty()) devices.take(2).forEach { selected.add(it.address) }

        for (d in devices) {
            val state = a2dp?.getConnectionState(d) ?: BluetoothProfile.STATE_DISCONNECTED
            val label = when (state) {
                BluetoothProfile.STATE_CONNECTED -> "🟢 Connectée"
                BluetoothProfile.STATE_CONNECTING -> "🟡 Connexion en cours…"
                BluetoothProfile.STATE_DISCONNECTING -> "🟠 Déconnexion…"
                else -> "🔴 Non connectée"
            }
            listLayout.addView(CheckBox(this).apply {
                text = "${d.name ?: d.address}\n$label"
                isChecked = d.address in selected
                setOnCheckedChangeListener { _, c -> if (c) selected.add(d.address) else selected.remove(d.address) }
            })
        }
    }

    private fun connectSelected() {
        val ad = adapter ?: return
        if (!hasPerm()) return
        val targets = ad.bondedDevices.filter { it.address in selected }
        if (targets.size < 2) {
            Toast.makeText(this, "Sélectionnez deux enceintes.", Toast.LENGTH_SHORT).show()
            return
        }
        var ok = 0
        for (d in targets.take(2)) if (connectDevice(d)) ok++
        Toast.makeText(
            this,
            if (ok == 2) "Connexion lancée sur les deux enceintes."
            else "Connexion automatique impossible : utilisez les réglages Bluetooth.",
            Toast.LENGTH_LONG
        ).show()
    }

    // Méthode cachée d'Android (fonctionne sur Android 8, parfois bloquée sur les versions récentes).
    private fun connectDevice(d: BluetoothDevice): Boolean = try {
        val m = BluetoothA2dp::class.java.getMethod("connect", BluetoothDevice::class.java)
        (m.invoke(a2dp, d) as? Boolean) ?: false
    } catch (e: Exception) { false }

    private fun startTone() {
        if (playing) return
        playing = true
        toneButton.text = "■ Arrêter le son de test"
        val stereo = stereoMode
        Thread {
            val rate = 44100
            val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            @Suppress("DEPRECATION")
            val track = AudioTrack(
                AudioManager.STREAM_MUSIC, rate, AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT, minBuf * 2, AudioTrack.MODE_STREAM
            )
            track.play()
            val frames = 2048
            val buf = ShortArray(frames * 2)
            var n = 0L
            while (playing) {
                for (i in 0 until frames) {
                    val leftTurn = (n / rate) % 2 == 0L
                    val freq = if (!stereo || leftTurn) 440.0 else 660.0
                    val v = (sin(2 * PI * freq * n / rate) * 9000).toInt().toShort()
                    val zero: Short = 0
                    buf[2 * i] = if (!stereo || leftTurn) v else zero
                    buf[2 * i + 1] = if (!stereo || !leftTurn) v else zero
                    n++
                }
                track.write(buf, 0, buf.size)
            }
            track.stop()
            track.release()
        }.start()
    }

    private fun stopTone() {
        playing = false
        toneButton.text = "▶ Lancer le son de test"
    }

    override fun onResume() {
        super.onResume()
        volBar.progress = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        updateVolLabel()
        refresh()
    }

    override fun onPause() { super.onPause(); stopTone() }

    override fun onDestroy() {
        super.onDestroy()
        if (registered) try { unregisterReceiver(receiver) } catch (_: Exception) {}
    }
}
