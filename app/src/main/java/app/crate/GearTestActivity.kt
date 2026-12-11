package app.crate

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.crate.core.audio.AudioDevices
import app.crate.core.audio.AudioEngine
import app.crate.core.bugreport.AppInfo
import app.crate.core.bugreport.CrateActivity
import app.crate.core.push.Push2
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.log10

/**
 * Session 2: the gear checks. Listens to the 2i2, measures the round-trip delay, records a
 * test file, times the pads (screen and Push 2), and tries recording other apps. Results are kept in a list that
 * can be saved to the user's folder (Tests/), and every result also goes into the log.
 */
class GearTestActivity : CrateActivity() {
    private val storage by lazy { StorageFolder(this) }
    private val ui = Handler(Looper.getMainLooper())
    private val results = mutableListOf<String>()

    private lateinit var deviceText: TextView
    private lateinit var startButton: Button
    private lateinit var meterText: TextView
    private lateinit var delayText: TextView
    private lateinit var delayButton: Button
    private lateinit var recordText: TextView
    private lateinit var recordButton: Button
    private lateinit var padText: TextView
    private lateinit var captureText: TextView
    private lateinit var captureButton: Button
    private lateinit var resultsText: TextView
    private lateinit var pushText: TextView
    private lateinit var pushPadsText: TextView
    private var push: Push2? = null
    @Volatile private var pushHits = 0
    @Volatile private var lastPushVelocity = 0
    @Volatile private var lastPushOther = ""

    @Volatile private var running = false
    @Volatile private var restarting = false
    @Volatile private var starting = false
    private var afterStart: (() -> Unit)? = null
    @Volatile private var recordingTest = false
    private var analysing = false

    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startEngine() else { afterStart = null; note("Microphone permission refused: the input tests need it.") }
    }
    private var afterMicPermission: (() -> Unit)? = null
    private val askMicForCapture = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) afterMicPermission?.invoke() else note("Microphone permission refused: recording other apps needs it.")
    }
    private val askCapture = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val data = r.data
        if (r.resultCode == Activity.RESULT_OK && data != null) {
            captureText.text = "Recording other apps for 10 seconds… play something in Spotify, YouTube or another app now."
            CaptureService.start(this, r.resultCode, data, 10)
        } else {
            captureButton.isEnabled = true
            captureText.text = "Cancelled."
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            updateStatus()
            ui.postDelayed(this, 100)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildScreen())
        CaptureService.listener = ::onCaptureDone
        refreshDevices()
    }

    // When a USB audio device (the 2i2) is plugged in or out while running, move the sound to it.
    private val deviceWatch = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = usbChanged(added, "plugged in")
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = usbChanged(removed, "unplugged")
    }
    private var firstDeviceCallback = true

    private fun usbChanged(devices: Array<out AudioDeviceInfo>, what: String) {
        // Android reports every existing device once when the callback is registered: ignore that.
        if (firstDeviceCallback) return
        val usb = devices.filter { it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET }
        if (usb.isEmpty()) return
        refreshDevices()
        if (running || restarting) restartEngine("${usb.first().productName} $what")
    }

    override fun onResume() {
        super.onResume()
        refreshDevices()
        ui.post(poll)
    }

    override fun onStart() {
        super.onStart()
        firstDeviceCallback = true
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(deviceWatch, ui)
        ui.post { firstDeviceCallback = false }
    }

    override fun onStop() {
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(deviceWatch)
        super.onStop()
    }

    override fun onPause() {
        ui.removeCallbacks(poll)
        super.onPause()
    }

    override fun onDestroy() {
        CaptureService.listener = null
        push?.stop()
        recordingTest = false
        if (running) thread { AudioEngine.stopStreams() }
        super.onDestroy()
    }

    // ---------------------------------------------------------------- screen

    private fun buildScreen(): View {
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = dp(20)
            setPadding(p, p, p, dp(96))
        }
        column.addView(TextView(this).apply {
            text = "Gear tests"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            typeface = Typeface.DEFAULT_BOLD
        })
        column.addView(TextView(this).apply {
            text = "Session 2 checks. Plug the 2i2 into the hub first. Keep the 2i2's Direct Monitor and the phone's volume low until you've heard what comes out."
            alpha = 0.75f
        })

        deviceText = TextView(this)
        startButton = button("Start listening") { if (running) stopEngine() else ensureRunning() }
        meterText = mono("Not running.")
        column.addView(card("1 · Listen to the 2i2", deviceText, startButton, meterText,
            hint("Play a record or talk into a mic. Both meters should move. The last 30 seconds now go into bug reports too.")))

        delayText = TextView(this)
        delayButton = button("Measure the round trip") { startDelayTest() }
        column.addView(card("2 · Round-trip delay",
            hint("Connect a loop, either:\n• 2i2 outputs → a WARM2 line input (fader up), WARM2 record out → 2i2 inputs, or\n• the FX loop: WARM2 FX send → 2i2 inputs, 2i2 outputs → WARM2 FX return.\nThe app plays 8 short hiss bursts and times how long they take to come back. Run it once for each way you'll use."),
            delayButton, delayText))

        recordText = TextView(this)
        recordButton = button("Record 20 seconds") { recordTwentySeconds() }
        column.addView(card("3 · Recording test",
            hint("Records 20 seconds from the 2i2 (or the phone's mic) to your folder as Tests/recording-….wav (24-bit). Starts listening by itself. It plays nothing. Afterwards, listen back on the laptop: is it clean, no clicks or gaps?"),
            recordButton, recordText))

        padText = mono("No hits yet.")
        column.addView(card("4 · Pad timing", hint("Tap the pads in time with a record or a metronome. Does the sound feel instant? With headphones on the 2i2, turn up the 2i2's headphone knob and check that \"Playing through\" (section 1) names the 2i2."),
            pads(), padText, button("Reset pad timing") { AudioEngine.resetPadStats() }))

        pushText = TextView(this).apply { text = "Not connected." }
        pushPadsText = mono("")
        column.addView(card("6 · Push 2",
            hint("Plug the Push 2 into the hub with its own power supply on, then tap Connect. The pads light in four colours: bottom left kick, bottom right snare, top left hat, top right rim. Hit softly and hard: the sound follows how hard you hit. Pads flash white while held."),
            button("Connect Push 2") { connectPush() }, pushText, pushPadsText))

        captureText = TextView(this)
        captureButton = button("Record other apps for 10 seconds") { startCapture() }
        column.addView(card("5 · Other apps (Spotify, YouTube…)",
            hint("Android asks to share your screen: choose \"Entire screen\". Then start playing in the other app. The file goes to Tests/other-apps-….wav. Some apps (often Spotify) block this, which gives silence."),
            captureButton, captureText))

        resultsText = mono("Nothing yet.")
        column.addView(card("Results", resultsText,
            button("Save results to your folder") { saveResults() }))

        val scroll = ScrollView(this).apply { addView(column) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        return scroll
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun pads(): View {
        val names = listOf("Kick", "Snare", "Hat", "Rim")
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for (row in 0 until 2) {
            val line = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (col in 0 until 2) {
                val index = row * 2 + col
                val pad = TextView(this).apply {
                    text = names[index]
                    gravity = Gravity.CENTER
                    setTextColor(Color.WHITE)
                    typeface = Typeface.DEFAULT_BOLD
                    val bg = GradientDrawable().apply { cornerRadius = dp(12).toFloat(); setColor(0xFF34343A.toInt()) }
                    background = bg
                    // Ask for touches as they happen, not batched to the screen's frames.
                    requestUnbufferedDispatch(InputDevice.SOURCE_CLASS_POINTER)
                    setOnTouchListener { _, e ->
                        when (e.actionMasked) {
                            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                                // Straight to the engine on touch-down; eventTime is the moment the screen saw the finger.
                                if (running) AudioEngine.padHit(index, e.eventTime * 1_000_000L)
                                else if (!restarting) {
                                    padText.text = "Starting the sound… tap again in a moment."
                                    ensureRunning()
                                }
                                bg.setColor(0xFFE5432D.toInt())
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> bg.setColor(0xFF34343A.toInt())
                        }
                        true
                    }
                }
                line.addView(pad, LinearLayout.LayoutParams(0, dp(96), 1f).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) })
            }
            grid.addView(line)
        }
        return grid
    }

    // ---------------------------------------------------------------- engine

    private fun refreshDevices() {
        deviceText.text = AudioDevices.pick(this).describe()
    }

    /** Starts listening if it isn't already, then runs [then]. */
    private fun ensureRunning(then: (() -> Unit)? = null) {
        if (running) { then?.invoke(); return }
        if (starting) return
        afterStart = then
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startEngine()
        else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun startEngine() {
        if (starting) return // a second tap while starting would open the streams twice
        starting = true
        val choice = AudioDevices.pick(this)
        deviceText.text = choice.describe()
        startButton.isEnabled = false
        thread(name = "engine-start") {
            val error = AudioEngine.startStreams(choice.input?.id ?: 0, choice.output?.id ?: 0, withInput = true)
            runOnUiThread {
                starting = false
                startButton.isEnabled = true
                if (error == null) {
                    running = true
                    if (AudioEngine.status().padHits == 0) padText.text = "Ready: tap the pads."
                    startButton.text = "Stop"
                    val s = AudioEngine.status()
                    note("Started: ${choice.describe()}. ${s.sampleRate} Hz, buffer ${s.bufferSize} frames (burst ${s.framesPerBurst}), " +
                        "input ${s.inputChannels} ch, " + (if (s.exclusive) "exclusive" else "shared (not the fastest path)"))
                    afterStart?.invoke()
                } else {
                    note("Couldn't start: $error")
                    recordText.text = "Couldn't start listening: $error"
                }
                afterStart = null
            }
        }
    }

    /** Stops and starts again on whatever is plugged in now. */
    private fun restartEngine(why: String) {
        if (restarting) return
        restarting = true
        running = false
        recordingTest = false
        meterText.text = "$why: switching…"
        note("$why: switching the sound over.")
        thread(name = "engine-restart") {
            AudioEngine.stopStreams()
            Thread.sleep(500) // give Android a moment to finish setting up the device
            runOnUiThread {
                restarting = false
                startEngine()
            }
        }
    }

    private fun deviceName(id: Int): String {
        if (id <= 0) return "?"
        val all = getSystemService(AudioManager::class.java).getDevices(AudioManager.GET_DEVICES_ALL)
        return all.firstOrNull { it.id == id }?.productName?.toString() ?: "device $id"
    }

    private fun stopEngine() {
        recordingTest = false
        running = false
        startButton.text = "Start listening"
        thread { AudioEngine.stopStreams() }
    }

    private fun updateStatus() {
        if (!running) return
        val s = AudioEngine.status()
        if (s.disconnected) {
            restartEngine("The sound route changed")
            return
        }
        meterText.text = buildString {
            appendLine("Playing through: ${deviceName(s.outputDeviceId)}")
            appendLine("Listening to: ${deviceName(s.inputDeviceId)}")
            appendLine("In 1 " + bar(s.peakLeft) + " " + AudioEngine.dbText(s.peakLeft))
            appendLine("In 2 " + bar(s.peakRight) + " " + AudioEngine.dbText(s.peakRight))
            appendLine("Delay estimates: out ${ms(s.outputDelayMs)}, in ${ms(s.inputDelayMs)}")
            append("Glitches: ${s.glitches} · input gaps: ${s.inputGapFrames} frames")
            if (s.recordingDropped > 0) append(" · recording dropped ${s.recordingDropped}")
        }
        if (s.pushHits > 0 || pushHits > 0) {
            val out = s.outputDelayMs ?: 0.0
            pushPadsText.text = buildString {
                appendLine("Pad hits: $pushHits · last velocity $lastPushVelocity of 127")
                if (s.pushHits > 0) appendLine("Push 2 → sound starts in the app: avg %.1f ms, worst %.1f ms".format(s.pushAverageMs, s.pushMaxMs))
                if (s.pushHits > 0) appendLine("About %.0f ms in total, plus the output".format(s.pushAverageMs + out))
                if (lastPushOther.isNotEmpty()) append("Last button/encoder: $lastPushOther")
            }.trimEnd()
        }
        if (s.padHits > 0) {
            val out = s.outputDelayMs ?: 0.0
            padText.text = "Hits: ${s.padHits}\nTouch → sound starts in the app: avg %.1f ms, worst %.1f ms\nPlus the output: %.1f ms\nAbout %.0f ms in total after the screen sees your finger (the screen itself adds a little more)"
                .format(s.padAverageMs, s.padMaxMs, out, s.padAverageMs + out)
            if (s.padsNotCounted > 0) padText.text = "${padText.text}\n(${s.padsNotCounted} hit(s) not counted: they landed while the sound was starting)"
        }
        if (s.delayTestState == 2 && !analysing) {
            analysing = true
            delayText.text = "Working it out…"
            thread(name = "delay-analyse") {
                val r = AudioEngine.analyseDelayTest()
                runOnUiThread {
                    analysing = false
                    delayButton.isEnabled = true
                    delayText.text = r.describe()
                    note("Round trip: " + r.describe())
                }
            }
        }
    }

    private fun startDelayTest() {
        if (!running) return ensureRunning { startDelayTest() }
        if (AudioEngine.startDelayTest()) {
            delayButton.isEnabled = false
            delayText.text = "Listening… (about 6 seconds)"
        }
    }

    private fun recordTwentySeconds() {
        val root = storage.root() ?: run {
            recordText.text = "No folder chosen yet: choose one on the first screen."
            return note("Recording test: no folder chosen.")
        }
        if (!running) {
            recordText.text = "Starting to listen…"
            return ensureRunning { recordTwentySeconds() }
        }
        recordButton.isEnabled = false
        recordingTest = true
        recordText.text = "Recording 20 seconds…"
        thread(name = "record-test") {
            val message = runCatching {
                val rate = AudioEngine.status().sampleRate.takeIf { it > 0 } ?: 48_000
                val name = "recording-" + stamp() + ".wav"
                val wav = WavFile(File(cacheDir, name), rate)
                val buf = FloatArray(8192)
                AudioEngine.recordStart()
                val target = rate.toLong() * 2 * 20
                var total = 0L
                var lastData = System.currentTimeMillis()
                var shownSecond = -1
                try {
                    while (total < target && recordingTest) {
                        val n = AudioEngine.recordRead(buf)
                        if (n == 0) {
                            if (System.currentTimeMillis() - lastData > 3000) error("no audio arrived for 3 seconds")
                            Thread.sleep(20); continue
                        }
                        lastData = System.currentTimeMillis()
                        val keep = minOf(n.toLong(), target - total).toInt()
                        wav.write(buf, keep)
                        total += keep
                        val second = (total / 2 / rate).toInt()
                        if (second != shownSecond) {
                            shownSecond = second
                            runOnUiThread { recordText.text = "Recording… $second of 20 seconds" }
                        }
                    }
                    if (total < target) error("stopped early (listening was stopped)")
                } finally {
                    AudioEngine.recordStop()
                    wav.finish()
                }
                val dropped = AudioEngine.status().recordingDropped
                val saved = WavFile.copyTo(applicationContext, root, wav.file)
                "Saved $saved (%.1f s)".format(total / 2.0 / rate) + if (dropped > 0) ", but $dropped samples were lost" else ", nothing lost"
            }.getOrElse { Log.e(TAG, "Record test failed", it); "Recording failed: ${it.message}" }
            runOnUiThread {
                recordingTest = false
                recordButton.isEnabled = true
                recordText.text = message
                note("Recording test: $message")
            }
        }
    }

    // ---------------------------------------------------------------- Push 2

    private val padColours = intArrayOf(Push2.Colour.RED, Push2.Colour.BLUE, Push2.Colour.GREEN, Push2.Colour.GREY)

    /** Which test sound a pad plays: one quarter of the grid each. */
    private fun soundFor(row: Int, col: Int) = (if (row >= 4) 2 else 0) + (if (col >= 4) 1 else 0)

    private fun connectPush() {
        ensureRunning {
            push?.stop()
            pushText.text = "Looking for Push 2…"
            push = Push2(this, object : Push2.Listener {
                override fun onPadDown(row: Int, col: Int, velocity: Int, timeNanos: Long) {
                    AudioEngine.padHit(soundFor(row, col), timeNanos, velocity / 127f, fromPush = true)
                    push?.setPad(row, col, Push2.Colour.WHITE)
                    pushHits++
                    lastPushVelocity = velocity
                }

                override fun onPadUp(row: Int, col: Int) {
                    push?.setPad(row, col, padColours[soundFor(row, col)])
                }

                override fun onOtherMessage(hex: String) { lastPushOther = hex }

                override fun onState(text: String, connected: Boolean) {
                    runOnUiThread {
                        pushText.text = text
                        note("Push 2: $text")
                        if (connected) {
                            AudioEngine.resetPadStats()
                            for (r in 0..7) for (c in 0..7) push?.setPad(r, c, padColours[soundFor(r, c)])
                        }
                    }
                }
            })
            push?.start()
        }
    }

    private fun startCapture() {
        val go = {
            captureButton.isEnabled = false
            val mpm = getSystemService(MediaProjectionManager::class.java)
            askCapture.launch(mpm.createScreenCaptureIntent())
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) go()
        else { afterMicPermission = go; askMicForCapture.launch(Manifest.permission.RECORD_AUDIO) }
    }

    private fun onCaptureDone(r: CaptureService.Result) {
        captureButton.isEnabled = true
        if (r.file == null) {
            captureText.text = "Couldn't record other apps: ${r.error}"
            note("Other apps: failed: ${r.error}")
            return
        }
        val root = storage.root()
        val heard = if (r.peak < 0.001f) "SILENCE (the app blocks it, or nothing was playing)" else "sound, loudest ${AudioEngine.dbText(r.peak)}"
        thread {
            val where = runCatching { if (root != null) WavFile.copyTo(applicationContext, root, r.file) else "app cache only (no folder chosen)" }
                .getOrElse { "not saved: ${it.message}" }
            runOnUiThread {
                captureText.text = "Heard $heard. Saved $where."
                note("Other apps: heard $heard. File: $where")
            }
        }
    }

    // ---------------------------------------------------------------- results

    private fun note(text: String) {
        val line = SimpleDateFormat("HH:mm:ss", Locale.UK).format(Date()) + "  " + text
        Log.i(TAG, line)
        results += line
        resultsText.text = results.joinToString("\n")
    }

    private fun saveResults() {
        val root = storage.root() ?: return note("Choose your folder on the first screen first.")
        val body = buildString {
            appendLine("Crate gear test results")
            appendLine("App ${AppInfo.version(this@GearTestActivity)} on ${AppInfo.device()}")
            appendLine()
            results.forEach(::appendLine)
            appendLine()
            appendLine("Numbers at the moment of saving")
            appendLine(if (running) meterText.text.toString() else "Not running.")
            appendLine()
            appendLine("Screen pads: ${padText.text}")
            appendLine("Push 2: ${pushText.text} ${pushPadsText.text}".trimEnd())
            appendLine("Round trip: ${delayText.text.ifEmpty { "not run" }}")
            appendLine("Recording test: ${recordText.text.ifEmpty { "not run" }}")
            appendLine("Other apps: ${captureText.text.ifEmpty { "not run" }}")
        }
        thread {
            val msg = runCatching {
                val name = "results-${stamp()}.txt"
                SafeFiles.writeNew(applicationContext, SafeFiles.folder(root, "Tests"), name, body.toByteArray())
                "Saved Tests/$name"
            }.getOrElse { "Couldn't save: ${it.message}" }
            runOnUiThread { note(msg) }
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun stamp() = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.UK).format(Date())

    private fun bar(peak: Float): String {
        val db = if (peak <= 0f) -60.0 else 20 * log10(peak.toDouble())
        val filled = (((db + 60) / 60) * 20).toInt().coerceIn(0, 20)
        return "█".repeat(filled) + "░".repeat(20 - filled) + if (peak >= 0.99f) " CLIP" else ""
    }

    private fun ms(v: Double?) = v?.let { "%.1f ms".format(it) } ?: "unknown"

    private fun card(title: String, vararg content: View): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(16)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            cornerRadius = dp(16).toFloat()
            setStroke(dp(1), 0x55888888)
        }
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(16) }
        addView(TextView(context).apply {
            text = title
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(8))
        })
        content.forEach { addView(it) }
    }

    private fun hint(text: String) = TextView(this).apply { this.text = text; alpha = 0.75f; setPadding(0, 0, 0, dp(6)) }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun mono(initial: String) = TextView(this).apply {
        text = initial
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextIsSelectable(true)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private companion object {
        const val TAG = "CrateTest"
    }
}
