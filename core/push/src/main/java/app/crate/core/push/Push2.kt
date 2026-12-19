package app.crate.core.push

import android.content.Context
import android.media.midi.MidiDevice
import android.media.midi.MidiDeviceInfo
import android.media.midi.MidiInputPort
import android.media.midi.MidiManager
import android.media.midi.MidiOutputPort
import android.media.midi.MidiReceiver
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.util.concurrent.Executors

/**
 * Ableton Push 2 over USB MIDI, through Android's MIDI service (no USB permission prompt).
 *
 * First version, for the gear tests: finds the Push, switches it to User mode so its pads
 * send plain notes, reports pad hits with their MIDI arrival time, and lights pads.
 * Pads are notes 36 (bottom left) to 99 (top right), 8 per row. Push 2's own screen comes later.
 *
 * Events arrive on a MIDI thread: keep listeners quick (play the sound, post UI work).
 */
class Push2(context: Context, target: Listener) {
    interface Listener {
        /** [row] 0 is the bottom row, [col] 0 the left. [timeNanos] on the System.nanoTime() clock. */
        fun onPadDown(row: Int, col: Int, velocity: Int, timeNanos: Long)
        fun onPadUp(row: Int, col: Int)
        /** One of the 8 knobs above the screen turned: [index] 0–7 from the left, [delta] steps (+ clockwise). */
        fun onKnob(index: Int, delta: Int) {}
        /** A button pressed or let go: [cc] is its number (see [Button]). */
        fun onButton(cc: Int, pressed: Boolean) {}
        /** Anything else (buttons, encoders, touch strip), as hex, for the test screen. */
        fun onOtherMessage(hex: String) {}
        /** Plain-language state: found, not found, unplugged… */
        fun onState(text: String, connected: Boolean)
    }

    /** Passes everything on, and puts each state line in the log too (for bug reports). */
    private val listener: Listener = object : Listener by target {
        override fun onState(text: String, connected: Boolean) {
            Log.i(TAG, "State: $text")
            target.onState(text, connected)
        }
    }

    private val midi: MidiManager? = context.getSystemService(MidiManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var device: MidiDevice? = null
    private var deviceInfo: MidiDeviceInfo? = null
    private val outputs = mutableListOf<MidiOutputPort>()
    private val inputs = mutableListOf<MidiInputPort>()
    private var started = false

    private val deviceCallback = object : MidiManager.DeviceCallback() {
        override fun onDeviceAdded(info: MidiDeviceInfo) {
            if (device == null && isPush(info)) open(info)
        }

        override fun onDeviceRemoved(info: MidiDeviceInfo) {
            if (info.id == deviceInfo?.id) {
                closeDevice()
                listener.onState("Push 2 unplugged.", false)
            }
        }
    }

    fun start() {
        val m = midi ?: return listener.onState("This phone has no MIDI support.", false)
        if (started) return
        started = true
        m.registerDeviceCallback(MidiManager.TRANSPORT_MIDI_BYTE_STREAM, executor, deviceCallback)
        val all = m.getDevicesForTransport(MidiManager.TRANSPORT_MIDI_BYTE_STREAM)
        val push = all.firstOrNull(::isPush)
        if (push != null) open(push)
        else listener.onState(
            "No Push 2 found. Plug it into the hub with its power supply on." +
                if (all.isNotEmpty()) " (MIDI devices seen: ${all.joinToString { name(it) }})" else "",
            false,
        )
    }

    fun stop() {
        if (!started) return
        started = false
        runCatching { midi?.unregisterDeviceCallback(deviceCallback) }
        closeDevice()
    }

    /** Lights a pad with a colour from Push 2's palette (see [Colour]). */
    fun setPad(row: Int, col: Int, colour: Int) {
        if (row !in 0..7 || col !in 0..7) return
        send(byteArrayOf(0x90.toByte(), (36 + row * 8 + col).toByte(), colour.coerceIn(0, 127).toByte()))
    }

    fun clearPads() {
        for (row in 0..7) for (col in 0..7) setPad(row, col, Colour.OFF)
    }

    // ------------------------------------------------------------------------

    private fun isPush(info: MidiDeviceInfo): Boolean = name(info).contains("Push 2", ignoreCase = true)

    private fun name(info: MidiDeviceInfo): String {
        val p = info.properties
        return p.getString(MidiDeviceInfo.PROPERTY_NAME)
            ?: listOfNotNull(p.getString(MidiDeviceInfo.PROPERTY_MANUFACTURER), p.getString(MidiDeviceInfo.PROPERTY_PRODUCT)).joinToString(" ")
                .ifBlank { "device ${info.id}" }
    }

    private fun open(info: MidiDeviceInfo) {
        deviceInfo = info
        listener.onState("Push 2 found, connecting…", false)
        midi?.openDevice(info, { d ->
            if (d == null) {
                deviceInfo = null
                listener.onState("Push 2 found but Android couldn't open it. Unplug it and plug it back in.", false)
                return@openDevice
            }
            device = d
            // Push 2 has a "Live" port and a "User" port. Listen on both; in User mode only one sends.
            for (i in 0 until info.outputPortCount) d.openOutputPort(i)?.let { it.connect(receiver); outputs += it }
            for (i in 0 until info.inputPortCount) d.openInputPort(i)?.let { inputs += it }
            send(SET_USER_MODE)
            Log.i(TAG, "Push 2 open: ${outputs.size}/${info.outputPortCount} out, ${inputs.size}/${info.inputPortCount} in ports")
            if (inputs.isEmpty()) {
                // Android lets only one screen send to Push 2 at a time.
                listener.onState("Push 2 is held by another screen, so its lights and buttons can't be set. " +
                    "Go back to the first screen and open this screen again, or unplug Push 2 and plug it back in.", true)
            } else listener.onState("Push 2 connected (${name(info)}).", true)
        }, main)
    }

    private fun closeDevice() {
        runCatching {
            if (inputs.isNotEmpty()) {
                clearPads()
                // Buttons too, so nothing is left lit that does nothing.
                for (cc in Button.ALL) setButton(cc, 0)
                send(SET_LIVE_MODE)
                // Give the messages time to reach Push 2 before the port closes (closing at once
                // dropped some, leaving a few pads lit).
                Thread.sleep(80)
            }
        }
        outputs.forEach { runCatching { it.disconnect(receiver); it.close() } }
        inputs.forEach { runCatching { it.close() } }
        outputs.clear(); inputs.clear()
        runCatching { device?.close() }
        device = null
        deviceInfo = null
    }

    private fun send(bytes: ByteArray) {
        for (port in inputs.toList()) runCatching { port.send(bytes, 0, bytes.size) }
            .onFailure { Log.w(TAG, "send failed", it) }
    }

    /** Splits the byte stream into messages. Handles running status and sysex. */
    private val receiver = object : MidiReceiver() {
        private var status = 0
        private val data = IntArray(2)
        private var count = 0
        private var inSysex = false

        override fun onSend(msg: ByteArray, offset: Int, count: Int, timestamp: Long) {
            for (i in offset until offset + count) handle(msg[i].toInt() and 0xFF, timestamp)
        }

        private fun handle(b: Int, time: Long) {
            if (inSysex) { if (b == 0xF7) inSysex = false; return }
            if (b >= 0xF8) return // clock and other real-time bytes
            if (b == 0xF0) { inSysex = true; return }
            if (b >= 0x80) { status = b; count = 0; return }
            if (status == 0) return
            data[count++] = b
            val needed = when (status and 0xF0) { 0xC0, 0xD0 -> 1; else -> 2 }
            if (count < needed) return
            count = 0
            message(status, data[0], data[1], time)
        }
    }

    private fun message(status: Int, d1: Int, d2: Int, time: Long) {
        val type = status and 0xF0
        // Knobs and buttons go in the log (for bug reports); pads don't, there are too many.
        if (type == 0xB0) Log.d(TAG, "CC %d = %d".format(d1, d2))
        val pad = d1 - 36
        val isPad = pad in 0..63
        when {
            type == 0x90 && isPad && d2 > 0 -> listener.onPadDown(pad / 8, pad % 8, d2, time)
            (type == 0x80 || (type == 0x90 && d2 == 0)) && isPad -> listener.onPadUp(pad / 8, pad % 8)
            type == 0xA0 -> Unit // pressure while holding a pad: ignored for now
            type == 0xB0 && d1 in 71..78 -> {
                // The knobs send how far they turned: 1–63 clockwise, 127 down to 65 anticlockwise.
                listener.onKnob(d1 - 71, if (d2 < 64) d2 else d2 - 128)
                listener.onOtherMessage("%02X %02X %02X".format(status, d1, d2))
            }
            type == 0xB0 -> {
                // Buttons send 127 when pressed and 0 when let go.
                listener.onButton(d1, d2 > 0)
                listener.onOtherMessage("%02X %02X %02X".format(status, d1, d2))
            }
            else -> listener.onOtherMessage("%02X %02X %02X".format(status, d1, d2))
        }
    }

    /** Lights a button (most are white only: 0 off, 1–127 brighter). */
    fun setButton(cc: Int, value: Int) {
        send(byteArrayOf(0xB0.toByte(), cc.coerceIn(0, 127).toByte(), value.coerceIn(0, 127).toByte()))
    }

    /** Some of Push 2's buttons, by the number they send (from Ableton's Push 2 MIDI notes). */
    object Button {
        const val NOTE = 50
        const val SESSION = 51
        const val OCTAVE_DOWN = 54
        const val OCTAVE_UP = 55
        const val SCALE = 58
        val ALL = intArrayOf(NOTE, SESSION, OCTAVE_DOWN, OCTAVE_UP, SCALE)
        const val LIT = 127
        /** Push 2's white palette: 16 is its "dark grey" (10 was nearly black, so it looked off). */
        const val DIM = 16
    }

    /** A few colours from Push 2's built-in palette. */
    object Colour {
        const val OFF = 0
        const val WHITE = 122
        const val GREY = 123
        const val DARK_GREY = 124
        const val BLUE = 125
        const val GREEN = 126
        const val RED = 127
    }

    private companion object {
        const val TAG = "CratePush"
        // Push 2 sysex "set MIDI mode": 1 = User (pads send plain notes), 0 = Live.
        val SET_USER_MODE = byteArrayOf(0xF0.toByte(), 0x00, 0x21, 0x1D, 0x01, 0x01, 0x0A, 0x01, 0xF7.toByte())
        val SET_LIVE_MODE = byteArrayOf(0xF0.toByte(), 0x00, 0x21, 0x1D, 0x01, 0x01, 0x0A, 0x00, 0xF7.toByte())
    }
}
