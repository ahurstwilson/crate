package app.crate.feature.records

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** One track: tap its BPM, set its side's speed, see what goes well next, send it to a deck. */
class TrackActivity : RecordsScreen() {
    private var record: Record? = null
    private var track: Track? = null
    private val tapper = TapTempo()

    private lateinit var saved: TextView
    private lateinit var live: TextView
    private lateinit var saveButton: android.widget.Button
    private lateinit var speedText: TextView
    private lateinit var nextBox: LinearLayout

    override fun build(): View {
        val r = collection?.record(intent.getLongExtra(RecordActivity.RECORD, -1))
        val t = r?.tracks?.getOrNull(intent.getIntExtra(TRACK, -1))
        record = r
        track = t
        if (r == null || t == null) return page(text("This track isn't in your collection any more."))

        saved = text(size = 16f)
        live = big("Tap along")
        saveButton = button("Save") { saveTapped() }
        speedText = text()
        nextBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        return page(
            text("${r.artist} – ${r.title}", alpha = 0.75f),
            title(listOf(t.position, t.title).filter { it.isNotBlank() }.joinToString("  ")),
            saved,
            card(
                heading("Tap BPM"),
                text("Play the record at 0% and tap the pad on every beat. 8 taps or more is best; keep going and it gets closer. A pause of 3 seconds starts again.", size = 13f, alpha = 0.7f),
                live,
                tapPad("TAP") { time -> tapper.tap(time); showTaps() },
                row(weighted(saveButton), weighted(button("Start again") { tapper.reset(); showTaps() })),
                row(
                    text("Or type it: "),
                    weighted(numberField("BPM") { typed = it }),
                    button("Save typed") { typed?.let { save(it, 0) } },
                ),
                row(weighted(button("Halve") { halveDouble(0.5) }), weighted(button("Double") { halveDouble(2.0) }), weighted(button("Clear BPM") { save(0.0, 0) })),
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
        save(bpm, tapper.count)
    }

    private fun halveDouble(f: Double) {
        val t = track ?: return
        if (t.bpm > 0) save(t.bpm * f, t.bpmTaps)
    }

    private fun save(bpm: Double, taps: Int) {
        val t = track ?: return
        if (bpm != 0.0 && (bpm < 30 || bpm > 300)) {
            android.widget.Toast.makeText(this, "That BPM looks wrong (30 to 300 expected)", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        t.bpm = Math.round(bpm * 10) / 10.0
        t.bpmTaps = taps
        t.bpmAt = if (bpm > 0) System.currentTimeMillis() else 0
        RecordsRepo.save()
        android.util.Log.i("CrateRecords", "BPM saved: ${t.bpm} ($taps taps)")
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
        saved.text = if (t.bpm > 0) "Saved: ${bpmText(t.bpm)} BPM" + (if (t.bpmTaps > 0) " from ${t.bpmTaps} taps" else " (typed)") else "No BPM yet"
        speedText.text = when {
            t.speed != null -> "This side plays at ${t.speed!!.label} rpm"
            r.speed != null -> "Same as the record: ${r.speed!!.label} rpm"
            else -> "Speed not known. Set it if you can: it lets the guide suggest 33/45 tricks."
        }
        showTaps()

        nextBox.removeAllViews()
        if (t.bpm <= 0) {
            nextBox.addView(text("Tap this track's BPM first.", alpha = 0.7f))
            return
        }
        val others = (collection?.allTracks() ?: emptyList()).filter { it.first !== r }
        val picks = suggestNext(t.bpm, others, { it.second.bpm }, { (rr, tt) -> tt.speedOn(rr) })
        nextBox.addView(text("By tempo only, closest first. Keys come later, from recordings, so these might still clash.", size = 13f, alpha = 0.7f))
        if (picks.isEmpty()) nextBox.addView(text("Nothing yet: tap more tracks' BPMs.", alpha = 0.7f))
        for (s in picks) {
            val (rr, tt) = s.item
            val how = buildString {
                append(pct(s.match.percent))
                if (s.match.timing != Match.Timing.SAME) append(", ").append(if (s.match.timing == Match.Timing.HALF) "half time" else "double time")
                if (s.match.speedChanged) append(", play at ${s.match.speed?.label}")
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
