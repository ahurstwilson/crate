package app.crate.feature.records

import android.app.AlertDialog
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

/**
 * Pitch guide for the two AT-LP140XPs: how far to move deck 2's fader to match deck 1,
 * which range to use, roughly where the fader goes, meet halfway, half/double time and 33/45 tricks.
 */
class PitchGuideActivity : RecordsScreen() {
    private lateinit var deck1Text: TextView
    private lateinit var deck2Text: TextView
    private lateinit var fader1Text: TextView
    private lateinit var answer: TextView
    private lateinit var rangeText: TextView
    private lateinit var fader: FaderView
    private lateinit var faderText: TextView
    private lateinit var pitchText: TextView
    private lateinit var halfwayText: TextView
    private lateinit var otherBox: LinearLayout

    override fun build(): View {
        deck1Text = text(size = 16f)
        deck2Text = text(size = 16f)
        fader1Text = text()
        answer = big()
        rangeText = text(size = 16f)
        fader = FaderView(this)
        faderText = text()
        pitchText = text(size = 14f, alpha = 0.8f)
        halfwayText = text()
        otherBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        return page(
            title("Pitch guide"),
            text("AT-LP140XP × 2. Deck 1 is playing; deck 2 is the one you're bringing in.", alpha = 0.75f),
            card(
                heading("Deck 1 · playing"),
                deck1Text,
                row(weighted(button("Pick track") { pick(Decks.one) }), weighted(button("Tap") { tapDialog(Decks.one) }), weighted(button("Clear") { Decks.one.clear(); refresh() })),
                fader1Text,
                row(
                    weighted(button("−0.5") { nudge(-0.5) }), weighted(button("−0.1") { nudge(-0.1) }),
                    weighted(button("0") { Decks.one.fader = 0.0; refresh() }),
                    weighted(button("+0.1") { nudge(0.1) }), weighted(button("+0.5") { nudge(0.5) }),
                ),
            ),
            card(
                heading("Deck 2 · cueing"),
                deck2Text,
                row(weighted(button("Pick track") { pick(Decks.two) }), weighted(button("Tap") { tapDialog(Decks.two) }), weighted(button("Clear") { Decks.two.clear(); refresh() })),
                button("Swap decks (deck 2 is now playing)") { swap() },
            ),
            card(heading("Move deck 2 to"), answer, rangeText, fader, faderText, pitchText),
            card(heading("Or meet halfway"), halfwayText),
            card(heading("Other ways"), otherBox),
        )
    }

    private fun nudge(d: Double) {
        Decks.one.fader = (Math.round((Decks.one.fader + d) * 10) / 10.0).coerceIn(-24.0, 24.0)
        refresh()
    }

    private fun pick(d: Decks.Deck) = pickTrack("Pick a track", onlyWithBpm = false) { r, t -> d.set(r, t); refresh() }

    private fun swap() {
        val one = Decks.one
        val two = Decks.two
        val playing = Triple(two.instanceId, two.trackIndex, two.typedBpm)
        // The record coming in becomes the playing one, at the fader it was matched to.
        val newFader = currentMatch()?.percent ?: 0.0
        two.instanceId = one.instanceId; two.trackIndex = one.trackIndex; two.typedBpm = one.typedBpm
        one.instanceId = playing.first; one.trackIndex = playing.second; one.typedBpm = playing.third
        one.fader = Math.round(newFader * 10) / 10.0
        refresh()
    }

    private fun currentMatch(): Match? {
        val c = collection
        val b1 = Decks.one.bpm(c) ?: return null
        val b2 = Decks.two.bpm(c) ?: return null
        return PitchGuide.matches(b1, Decks.one.fader, b2, Decks.two.speed(c)).first()
    }

    private fun deckLine(d: Decks.Deck): String {
        val c = collection
        val rt = d.recordTrack(c)
        val bpm = d.bpm(c)
        val name = rt?.let { (r, t) -> shortName(r, t) } ?: "Nothing picked"
        val speed = d.speed(c)?.let { " · ${it.label} rpm" } ?: ""
        val bpmPart = when {
            bpm == null -> "no BPM yet: tap it"
            d.typedBpm != null -> "${bpmText(bpm)} BPM (tapped here)"
            rt?.second?.bpmFrom == "lookup" -> "${bpmText(bpm)} BPM (looked up online: check it)"
            else -> "${bpmText(bpm)} BPM"
        }
        return "$name\n$bpmPart$speed"
    }

    override fun refresh() {
        val c = collection
        deck1Text.text = deckLine(Decks.one)
        deck2Text.text = deckLine(Decks.two)
        val b1 = Decks.one.bpm(c)
        val b2 = Decks.two.bpm(c)
        fader1Text.text = "Deck 1's fader is at ${pct(Decks.one.fader)}" +
            (b1?.let { " (sounds like ${bpmText(PitchGuide.heardBpm(it, Decks.one.fader))} BPM)" } ?: "")

        otherBox.removeAllViews()
        if (b1 == null || b2 == null) {
            answer.text = "—"
            rangeText.text = "Pick or tap both decks."
            fader.percent = null
            faderText.text = ""
            pitchText.text = ""
            halfwayText.text = "—"
            return
        }
        val options = PitchGuide.matches(b1, Decks.one.fader, b2, Decks.two.speed(c))
        val m = options.first()
        answer.text = pct(m.percent)
        if (m.range != null) {
            rangeText.text = "Use the ±${m.range}% range"
            fader.range = m.range
            fader.percent = m.percent
            faderText.text = faderWords(m.faderFraction ?: 0.0)
        } else {
            rangeText.text = "More than ±24%: too far for the fader. See other ways below."
            fader.range = 24
            fader.percent = null
            faderText.text = ""
        }
        val semi = semitones(m.percent)
        pitchText.text = "Pitch: this moves deck 2's sound ${if (semi >= 0) "up" else "down"} about ${String.format(java.util.Locale.UK, "%.1f", abs(semi))} of a step. " +
            when {
                abs(semi) < 0.35 -> "Small enough that it won't change whether records work together."
                abs(semi) < 1.0 -> "Noticeable side by side; records that worked together might start to clash."
                else -> "Big enough to change how they sit together: listen for a clash."
            }
        val k1 = Decks.one.recordTrack(c)?.second?.key ?: -1
        val k2 = Decks.two.recordTrack(c)?.second?.key ?: -1
        val fit = Keys.fit(k1, Decks.one.fader, k2, m.percent)
        pitchText.text = "Keys: " + when (fit) {
            Keys.Fit.WORKS -> "work together ✓"
            Keys.Fit.CLASHES -> "clash ✗ (try meet halfway, or another record)"
            Keys.Fit.BETWEEN -> "this move leaves them between keys, so they may sound a bit off together"
            Keys.Fit.UNKNOWN -> "not known for " + listOfNotNull(if (k1 < 0) "deck 1" else null, if (k2 < 0) "deck 2" else null).joinToString(" and ") + " yet (Listen on the track finds it)"
        } + "\n" + pitchText.text

        // Meet halfway: from scratch, both decks move about the same amount.
        val tf = when (m.timing) { Match.Timing.SAME -> 1.0; Match.Timing.HALF -> 0.5; Match.Timing.DOUBLE -> 2.0 }
        val (h1, h2) = PitchGuide.meetHalfway(b1, b2, tf)
        halfwayText.text = "Deck 1 to ${pct(h1)}, deck 2 to ${pct(h2)}" +
            (if (abs(Decks.one.fader) > 0.05) "\n(Deck 1 from where it is now: move it ${pct(h1 - Decks.one.fader)})" else "") +
            "\nHandy when one record would need a big move on its own."

        if (m.timing != Match.Timing.SAME) {
            otherBox.addView(text("Note: the plain match is ${m.timing.words}.", alpha = 0.8f))
        }
        val others = options.drop(1)
        if (others.isEmpty()) otherBox.addView(text("Nothing better than the match above.", alpha = 0.7f))
        for (o in others) {
            val how = buildList {
                if (o.speedChanged) add("play deck 2 at ${o.speed?.label} rpm")
                if (o.timing != Match.Timing.SAME) add(o.timing.words)
            }.joinToString(", ")
            // A speed change moves the key a lot (45 at 33 is about 5 steps down), so check it again.
            val from = Decks.two.speed(c)
            val sf = if (o.speedChanged && from != null && o.speed != null) o.speed.rpm / from.rpm else 1.0
            val oFit = Keys.fit(k1, Decks.one.fader, k2, o.percent, sf)
            val keyNote = if (oFit == Keys.Fit.UNKNOWN) "" else "\nKeys: ${oFit.words}"
            otherBox.addView(text("${how.replaceFirstChar { it.uppercase() }}, then ${pct(o.percent)} (±${o.range}% range)$keyNote").apply { setPadding(0, dp(6), 0, dp(6)) })
        }
    }

    /** Tap a deck's BPM here, and optionally save it to the track. */
    private fun tapDialog(d: Decks.Deck) {
        val tapper = TapTempo()
        val live = big("Tap along")
        val pad = tapPad("TAP") { time ->
            tapper.tap(time)
            val bpm = tapper.bpm()
            live.text = if (bpm == null) "${tapper.count} taps…" else "${bpmText(bpm)} BPM · ${tapper.count} taps"
        }
        val rt = d.recordTrack(collection)
        val note = text(
            "Tap with the deck's fader at 0%." + (rt?.let { "\nTrack: ${shortName(it.first, it.second)}" } ?: ""),
            size = 13f, alpha = 0.7f,
        )
        val builder = AlertDialog.Builder(this)
            .setTitle("Tap BPM")
            .setView(column(20, note, live, pad))
            .setPositiveButton("Use") { _, _ ->
                tapper.bpm()?.let { d.typedBpm = Math.round(it * 10) / 10.0 }
                refresh()
            }
            .setNegativeButton("Cancel", null)
        if (rt != null) builder.setNeutralButton("Use and save to track") { _, _ ->
            tapper.bpm()?.let {
                rt.second.bpm = Math.round(it * 10) / 10.0
                rt.second.bpmTaps = tapper.count
                rt.second.bpmAt = System.currentTimeMillis()
                d.typedBpm = null
                RecordsRepo.save()
            }
            refresh()
        }
        builder.show()
    }
}
