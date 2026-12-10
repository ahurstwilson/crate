package app.crate.feature.records

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** One track: listen for its BPM and key, tap it, look it up, set its side's speed, see what goes well next. */
class TrackActivity : RecordsScreen() {
    private var record: Record? = null
    private var track: Track? = null
    private val tapper = TapTempo()
    private var listener: Listener? = null
    private var heard: Analysis.Result? = null

    private lateinit var saved: TextView
    private lateinit var live: TextView
    private lateinit var saveButton: android.widget.Button
    private lateinit var listenButton: android.widget.Button
    private lateinit var listenText: TextView
    private lateinit var listenSave: android.widget.Button
    private lateinit var lookupButton: android.widget.Button
    private lateinit var lookupBox: LinearLayout
    private lateinit var speedText: TextView
    private lateinit var nextBox: LinearLayout

    private val askMic = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) listen() else listenText.text = "Crate needs the microphone permission to listen."
    }

    override fun build(): View {
        val r = collection?.record(intent.getLongExtra(RecordActivity.RECORD, -1))
        val t = r?.tracks?.getOrNull(intent.getIntExtra(TRACK, -1))
        record = r
        track = t
        if (r == null || t == null) return page(text("This track isn't in your collection any more."))

        saved = text(size = 16f)
        live = big("Tap along")
        saveButton = button("Save") { saveTapped() }
        listenButton = button("Listen") { if (listener != null) stopListening() else listen() }
        listenText = text()
        listenSave = button("Save this BPM and key") { saveHeard() }.apply { visibility = View.GONE }
        lookupButton = button("Look up online") { lookUp() }
        lookupBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        speedText = text()
        nextBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        return page(
            text("${r.artist} – ${r.title}", alpha = 0.75f),
            title(listOf(t.position, t.title).filter { it.isNotBlank() }.joinToString("  ")),
            saved,
            card(
                heading("Listen"),
                text("Play this track with the fader at 0%, then tap Listen. Crate listens for ${Listener.SECONDS} seconds and works out the BPM and key. " +
                    "Pick a part with drums, not the intro or a breakdown.", size = 13f, alpha = 0.7f),
                listenButton,
                listenText,
                listenSave,
            ),
            card(
                heading("Tap BPM"),
                text("Play the record at 0% and tap the pad on every beat. 8 taps or more is best; keep going and it gets closer. A pause of 3 seconds starts again.", size = 13f, alpha = 0.7f),
                live,
                tapPad("TAP") { time -> tapper.tap(time); showTaps() },
                row(weighted(saveButton), weighted(button("Start again") { tapper.reset(); showTaps() })),
                row(
                    text("Or type it: "),
                    weighted(numberField("BPM") { typed = it }),
                    button("Save typed") { typed?.let { save(it, 0, "typed") } },
                ),
                row(weighted(button("Halve") { halveDouble(0.5) }), weighted(button("Double") { halveDouble(2.0) }), weighted(button("Clear BPM") { save(0.0, 0, "") })),
            ),
            card(
                heading("Look up online"),
                text("Deezer and GetSongBPM know some tracks. They describe the release, which may not be your pressing or mix, so check by ear.", size = 13f, alpha = 0.7f),
                lookupButton,
                lookupBox,
            ),
            card(
                heading("Speed for this side"),
                speedText,
                row(
                    weighted(button("33") { setSpeed(Speed.S33) }),
                    weighted(button("45") { setSpeed(Speed.S45) }),
                    weighted(button("Same as record") { setSpeed(null) }),
                ),
            ),
            card(
                heading("Use in the pitch guide"),
                row(
                    weighted(button("Deck 1 (playing)") { toDeck(Decks.one) }),
                    weighted(button("Deck 2 (cueing)") { toDeck(Decks.two) }),
                ),
            ),
            card(heading("Goes well next"), nextBox),
        )
    }

    private var typed: Double? = null

    override fun onPause() {
        if (listener != null) stopListening()
        super.onPause()
    }

    // Listening

    private fun listen() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            askMic.launch(android.Manifest.permission.RECORD_AUDIO)
            return
        }
        heard = null
        listenSave.visibility = View.GONE
        val l = Listener(this)
        listener = l
        listenButton.text = "Stop"
        listenText.text = "Listening through ${l.inputName()}…"
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        l.start(object : Listener.Callback {
            override fun progress(seconds: Double, level: Float) {
                val bars = (level * 40).toInt().coerceIn(0, 20)
                listenText.text = "Listening through ${l.inputName()}: ${seconds.toInt()} of ${Listener.SECONDS} s\n" +
                    "Level " + "▮".repeat(bars) + "▯".repeat(20 - bars) + if (level >= 0.99f) "  too loud!" else ""
            }

            override fun done(result: Analysis.Result) {
                finishListening()
                heard = result
                listenText.text = heardText(result)
                listenSave.visibility = View.VISIBLE
            }

            override fun failed(message: String) {
                finishListening()
                listenText.text = message
            }
        })
    }

    private fun heardText(h: Analysis.Result): String = buildString {
        append("Heard ${String.format(java.util.Locale.UK, "%.2f", h.bpm)} BPM")
        append(if (h.bpmSure < 0.3) " (unsure: try a part with a clearer beat)" else "")
        append("\nKey: ")
        append(when {
            h.key < 0 -> "couldn't tell"
            h.keySure < 0.15 -> "found, but unsure"
            else -> "found"
        })
        val t = track
        if (t != null && t.bpm > 0) {
            val diff = h.bpm - t.bpm
            if (kotlin.math.abs(diff) > 1) append("\nThat's different from the saved ${bpmText(t.bpm)}. Was the fader at 0%? (Halve/Double fix half or double time.)")
        }
    }

    private fun stopListening() {
        listener?.stop()
        finishListening()
    }

    private fun finishListening() {
        listener = null
        listenButton.text = "Listen again"
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }

    private fun saveHeard() {
        val h = heard ?: return
        val t = track ?: return
        if (h.bpm > 0) {
            t.bpm = Math.round(h.bpm * 100) / 100.0
            t.bpmTaps = 0
            t.bpmSource = "listen"
            t.bpmAt = System.currentTimeMillis()
        }
        if (h.key >= 0) {
            t.key = h.key
            t.keySure = h.keySure
            t.keySource = "listen"
        }
        listenSave.visibility = View.GONE
        RecordsRepo.save()
        android.util.Log.i("CrateRecords", "Listen saved: ${t.bpm} BPM, key sure ${h.keySure}")
    }

    // Looking up

    private fun lookUp() {
        val r = record ?: return
        val t = track ?: return
        lookupButton.isEnabled = false
        lookupBox.removeAllViews()
        lookupBox.addView(text("Looking up…", alpha = 0.7f))
        val key = TokenVault(this, TokenVault.GETSONGBPM).read()
        kotlin.concurrent.thread(name = "lookup") {
            val found = runCatching { OnlineLookup.lookup(t.artist.ifBlank { r.artist }, t.title, key) }.getOrDefault(emptyList())
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                lookupButton.isEnabled = true
                lookupBox.removeAllViews()
                if (found.isEmpty()) lookupBox.addView(text("Nothing found." + if (key == null) " Adding a GetSongBPM key (Records → Discogs → More) finds more." else "", alpha = 0.7f))
                for (f in found) {
                    val what = listOfNotNull(
                        f.bpm.takeIf { it > 0 }?.let { "${bpmText(it)} BPM" },
                        if (f.key >= 0) "key found" else null,
                    ).joinToString(", ")
                    lookupBox.addView(row(
                        weighted(text("${f.source}: $what\n${f.artist} – ${f.title}", size = 14f)),
                        button("Use") { useFound(f) },
                    ))
                }
                if (found.any { it.source == "GetSongBPM" }) lookupBox.addView(text("BPM data from GetSongBPM.com", size = 12f, alpha = 0.6f))
            }
        }
    }

    private fun useFound(f: OnlineLookup.Found) {
        val t = track ?: return
        if (f.bpm > 0) save(f.bpm, 0, "lookup")
        if (f.key >= 0 && t.keySource != "listen") {
            t.key = f.key
            t.keySure = 0.3
            t.keySource = "lookup"
            RecordsRepo.save()
        }
    }

    // Tapping and saving

    private fun showTaps() {
        val bpm = tapper.bpm()
        live.text = when {
            tapper.count == 0 -> "Tap along"
            bpm == null -> "${tapper.count} taps…"
            else -> "${bpmText(bpm)} BPM"
        }
        saveButton.isEnabled = bpm != null && tapper.count >= 6
        saveButton.text = if (bpm != null) "Save ${bpmText(bpm)} (${tapper.count} taps, ±${String.format(java.util.Locale.UK, "%.1f", tapper.spread() ?: 0.0)})" else "Save"
    }

    private fun saveTapped() {
        val bpm = tapper.bpm() ?: return
        save(bpm, tapper.count, "tap")
    }

    private fun halveDouble(f: Double) {
        val t = track ?: return
        if (t.bpm > 0) save(t.bpm * f, t.bpmTaps, t.bpmFrom)
    }

    private fun save(bpm: Double, taps: Int, source: String) {
        val t = track ?: return
        if (bpm != 0.0 && (bpm < 30 || bpm > 300)) {
            android.widget.Toast.makeText(this, "That BPM looks wrong (30 to 300 expected)", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        t.bpm = if (source == "listen") Math.round(bpm * 100) / 100.0 else Math.round(bpm * 10) / 10.0
        t.bpmTaps = taps
        t.bpmSource = if (bpm > 0) source else ""
        t.bpmAt = if (bpm > 0) System.currentTimeMillis() else 0
        RecordsRepo.save()
        android.util.Log.i("CrateRecords", "BPM saved: ${t.bpm} ($source)")
    }

    private fun setSpeed(s: Speed?) {
        track?.speed = s
        RecordsRepo.save()
    }

    private fun toDeck(d: Decks.Deck) {
        val r = record ?: return
        val t = track ?: return
        d.set(r, t)
        startActivity(Intent(this, PitchGuideActivity::class.java))
    }

    override fun refresh() {
        val r = record ?: return
        val t = track ?: return
        saved.text = buildString {
            append(if (t.bpm > 0) "BPM: ${bpmWithSource(t)}" else "No BPM yet")
            append("\nKey: ").append(keyWords(t))
        }
        speedText.text = when {
            t.speed != null -> "This side plays at ${t.speed!!.label} rpm"
            r.speed != null -> "Same as the record: ${r.speed!!.label} rpm"
            else -> "Speed not known. Set it if you can: it lets the guide suggest 33/45 tricks."
        }
        showTaps()

        nextBox.removeAllViews()
        if (t.bpm <= 0) {
            nextBox.addView(text("Find this track's BPM first.", alpha = 0.7f))
            return
        }
        val others = (collection?.allTracks() ?: emptyList()).filter { it.first !== r }
        // Closest by tempo, then keys that clash drop down the list.
        val picks = suggestNext(t.bpm, others, { it.second.bpm }, { (rr, tt) -> tt.speedOn(rr) }, count = 40)
            .map { it to fitOf(t, it.item.first, it.item.second, it.match) }
            .sortedBy { (s, fit) -> kotlin.math.abs(s.match.percent) + when (fit) { Keys.Fit.WORKS -> 0.0; Keys.Fit.UNKNOWN -> 1.5; else -> 4.0 } }
            .take(5)
        nextBox.addView(text("Closest in tempo, with keys that work together first. Most keys aren't known yet: Listen to a track to add its key.", size = 13f, alpha = 0.7f))
        if (picks.isEmpty()) nextBox.addView(text("Nothing yet: find more tracks' BPMs.", alpha = 0.7f))
        for ((s, fit) in picks) {
            val (rr, tt) = s.item
            val how = buildString {
                append(pct(s.match.percent))
                if (s.match.timing != Match.Timing.SAME) append(", ").append(if (s.match.timing == Match.Timing.HALF) "half time" else "double time")
                if (s.match.speedChanged) append(", play at ${s.match.speed?.label}")
                append("\n").append(fit.words)
            }
            nextBox.addView(row(weighted(text(trackLine(rr, tt))), text(how)).apply {
                setPadding(0, dp(8), 0, dp(8))
                setOnClickListener {
                    Decks.one.set(r, t)
                    Decks.one.fader = 0.0
                    Decks.two.set(rr, tt)
                    startActivity(Intent(this@TrackActivity, PitchGuideActivity::class.java))
                }
            })
        }
    }

    companion object {
        const val TRACK = "track"
    }
}

/** Whether [other] (at match [m]) sits with [playing] played at 0%. */
fun fitOf(playing: Track, otherRecord: Record, other: Track, m: Match): Keys.Fit {
    val from = other.speedOn(otherRecord)
    val speedFactor = if (m.speedChanged && from != null && m.speed != null) m.speed.rpm / from.rpm else 1.0
    return Keys.fit(playing.key, 0.0, other.key, m.percent, speedFactor)
}

/** "122.37 BPM (listened)" */
fun bpmWithSource(t: Track): String = when (t.bpmFrom) {
    "listen" -> String.format(java.util.Locale.UK, "%.2f", t.bpm) + " BPM (listened)"
    "tap" -> "${bpmText(t.bpm)} BPM (${t.bpmTaps} taps)"
    "lookup" -> "${bpmText(t.bpm)} BPM (looked up online: check it)"
    else -> "${bpmText(t.bpm)} BPM (typed)"
}

/** The key in plain words: never its name. */
fun keyWords(t: Track): String = when {
    t.key < 0 -> "not known yet (Listen finds it)"
    t.keySource == "lookup" -> "looked up online (may be wrong; Listen to check)"
    t.keySure < 0.15 -> "found by listening, but unsure"
    else -> "found by listening"
}

/** What's on each deck in the pitch guide. Kept while the app is open. */
object Decks {
    class Deck {
        var instanceId: Long = -1
        var trackIndex: Int = -1
        /** A BPM typed or tapped on the guide, when no track is picked. */
        var typedBpm: Double? = null
        /** Where this deck's fader is now, in %. */
        var fader: Double = 0.0
        var range: Int = 8

        fun set(r: Record, t: Track) {
            instanceId = r.instanceId
            trackIndex = r.tracks.indexOf(t)
            typedBpm = null
        }

        fun clear() { instanceId = -1; trackIndex = -1; typedBpm = null }

        fun recordTrack(c: Collection?): Pair<Record, Track>? {
            val r = c?.record(instanceId) ?: return null
            val t = r.tracks.getOrNull(trackIndex) ?: return null
            return r to t
        }

        /** A BPM tapped on the guide wins over the saved one, until it's saved or the deck changes. */
        fun bpm(c: Collection?): Double? = typedBpm ?: recordTrack(c)?.second?.bpm?.takeIf { it > 0 }
        fun speed(c: Collection?): Speed? = recordTrack(c)?.let { (r, t) -> t.speedOn(r) }
    }

    val one = Deck()
    val two = Deck()
}
