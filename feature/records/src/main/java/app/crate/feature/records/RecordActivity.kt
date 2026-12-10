package app.crate.feature.records

import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView

/** One record: its details, its speed, and its tracks by side. Tap a track to tap its BPM. */
class RecordActivity : RecordsScreen() {
    private var record: Record? = null
    private lateinit var info: TextView
    private lateinit var speedText: TextView
    private lateinit var tracksBox: LinearLayout

    override fun build(): View {
        record = collection?.record(intent.getLongExtra(RECORD, -1))
        val r = record ?: return page(text("This record isn't in your collection any more."))
        info = text(alpha = 0.75f)
        speedText = text()
        tracksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        return page(
            title(r.title),
            text(r.artist, size = 18f),
            info,
            card(
                heading("Speed"),
                speedText,
                row(
                    weighted(button("33") { setSpeed(Speed.S33) }),
                    weighted(button("45") { setSpeed(Speed.S45) }),
                    weighted(button("Not sure") { setSpeed(null) }),
                ),
                text("If one side plays at a different speed, set it on that track.", size = 13f, alpha = 0.7f),
            ),
            card(heading("Tracks"), tracksBox),
        )
    }

    private fun setSpeed(s: Speed?) {
        record?.speed = s
        RecordsRepo.save()
    }

    override fun refresh() {
        val r = record ?: return
        info.text = listOf(
            r.year.takeIf { it > 0 }?.toString(),
            listOf(r.label, r.catNo).filter { it.isNotBlank() }.joinToString(" "),
            r.format,
            if (!r.inDiscogs) "No longer in your Discogs collection (kept for its BPMs)" else null,
        ).filter { !it.isNullOrBlank() }.joinToString("\n")
        speedText.text = r.speed?.let { "Plays at ${it.label} rpm" } ?: "Speed not known"

        tracksBox.removeAllViews()
        if (!r.tracklistLoaded && r.tracks.isEmpty()) {
            tracksBox.addView(text("The tracklist hasn't come from Discogs yet. Run Import on the Records screen.", alpha = 0.75f))
        }
        var lastSide: String? = null
        r.tracks.forEachIndexed { i, t ->
            if (t.side != lastSide && t.side.isNotBlank()) {
                tracksBox.addView(text("Side ${t.side}", size = 13f, alpha = 0.6f).apply { setPadding(0, dp(10), 0, 0) })
                lastSide = t.side
            }
            val bpm = (if (t.bpm > 0) "${bpmText(t.bpm)} BPM" + (if (t.bpmFrom == "lookup") "?" else "") else "no BPM") +
                (if (t.key >= 0) " · key" else "")
            val speed = t.speed?.let { " · ${it.label}" } ?: ""
            val artist = if (t.artist.isNotBlank()) "${t.artist} – " else ""
            tracksBox.addView(row(
                weighted(text("${t.position}  $artist${t.title}" + if (t.duration.isNotBlank()) "  (${t.duration})" else "")),
                text(bpm + speed, alpha = if (t.bpm > 0) 1f else 0.6f),
            ).apply {
                setPadding(0, dp(10), 0, dp(10))
                setOnClickListener {
                    startActivity(Intent(this@RecordActivity, TrackActivity::class.java).putExtra(RECORD, r.instanceId).putExtra(TrackActivity.TRACK, i))
                }
            })
        }
    }

    companion object {
        const val RECORD = "record"
    }
}
