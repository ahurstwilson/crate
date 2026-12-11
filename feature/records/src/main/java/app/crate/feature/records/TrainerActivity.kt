package app.crate.feature.records

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.random.Random

/**
 * Beatmatching trainer, on your own decks. The app picks two of your records with saved BPMs and
 * keeps the numbers hidden. You match deck 2 by ear, then say where its fader ended up; the app
 * says how close you got. Needs at least two tracks with a BPM.
 */
class TrainerActivity : RecordsScreen() {
    private class Round(val playing: Pair<Record, Track>, val cueing: Pair<Record, Track>, val fader1: Double, val right: Match)

    private var round: Round? = null
    private var answer = 0.0
    private var checked = false

    private lateinit var setup: TextView
    private lateinit var answerText: TextView
    private lateinit var answerBox: LinearLayout
    private lateinit var result: TextView
    private lateinit var history: TextView

    override fun build(): View {
        setup = text(size = 16f)
        answerText = big()
        result = text(size = 16f)
        history = text(alpha = 0.8f)
        answerBox = column(
            0,
            heading("Where did deck 2's fader end up?"),
            text("Read it off the fader as best you can.", size = 13f, alpha = 0.7f),
            answerText,
            row(weighted(button("−1") { move(-1.0) }), weighted(button("−0.1") { move(-0.1) }), weighted(button("+0.1") { move(0.1) }), weighted(button("+1") { move(1.0) })),
            button("Check") { check() },
            result,
        )
        return page(
            title("Trainer"),
            text("Match by ear: the BPMs stay hidden until you've done it. Uses your own records and decks, so the app makes no sound.", alpha = 0.75f),
            card(setup, button("New round") { newRound() }),
            card(answerBox),
            card(heading("How you're doing"), history),
        )
    }

    private fun move(d: Double) {
        if (checked) return
        answer = (Math.round((answer + d) * 10) / 10.0).coerceIn(-24.0, 24.0)
        answerText.text = pct(answer)
    }

    private fun newRound() {
        val tracks = (collection?.allTracks() ?: emptyList()).filter { it.second.bpm > 0 && it.second.bpmFrom != "lookup" }
        val rnd = Random(System.nanoTime())
        // Pairs that can be matched beat for beat (or half/double time) within ±8%, from different records.
        if (tracks.size >= 2) repeat(400) {
            val a = tracks.random(rnd)
            val b = tracks.random(rnd)
            if (a.first === b.first) return@repeat
            val fader1 = (rnd.nextInt(-6, 7) * 0.5) // deck 1 somewhere between −3% and +3%
            val m = PitchGuide.matches(a.second.bpm, fader1, b.second.bpm, null).first()
            if (m.range == 8 && abs(m.percent) > 0.3) {
                round = Round(a, b, fader1, m)
                answer = 0.0
                checked = false
                refresh()
                return
            }
        }
        round = null
        setup.text = if (tracks.size < 2) "Find the BPMs of at least two tracks on different records first (tap or Listen; looked-up BPMs don't count here)."
        else "Couldn't find two of your tracks within ±8% of each other. Tap a few more BPMs."
    }

    private fun check() {
        val r = round ?: return
        if (checked) return
        checked = true
        val b1 = PitchGuide.heardBpm(r.playing.second.bpm, r.fader1)
        val tf = when (r.right.timing) { Match.Timing.SAME -> 1.0; Match.Timing.HALF -> 0.5; Match.Timing.DOUBLE -> 2.0 }
        val yours = PitchGuide.heardBpm(r.cueing.second.bpm, answer)
        val off = yours - b1 * tf
        val points = TrainerScore.points(off)
        collection?.trainer?.add(TrainerRound(
            System.currentTimeMillis(), shortName(r.playing.first, r.playing.second), shortName(r.cueing.first, r.cueing.second),
            r.right.percent, answer, off, points,
        ))
        RecordsRepo.save()
        refresh()
    }

    override fun refresh() {
        val r = round
        answerBox.visibility = if (r == null) View.GONE else View.VISIBLE
        if (r == null) {
            if (setup.text.isNullOrBlank()) setup.text = "Tap New round to start."
        } else {
            setup.text = "Deck 1: ${shortName(r.playing.first, r.playing.second)}" +
                (r.playing.second.speedOn(r.playing.first)?.let { " at ${it.label} rpm" } ?: "") +
                ". Set its fader to ${pct(r.fader1)} (±8% range) and play it.\n\n" +
                "Deck 2: ${shortName(r.cueing.first, r.cueing.second)}" +
                (r.cueing.second.speedOn(r.cueing.first)?.let { " at ${it.label} rpm" } ?: "") +
                ". Start at 0% (±8% range) and match it to deck 1 by ear."
            answerText.text = pct(answer)
            result.text = if (!checked) "" else {
                val last = collection?.trainer?.lastOrNull()
                val off = last?.bpmOff ?: 0.0
                "Right answer: ${pct(r.right.percent)} · yours: ${pct(answer)}\n" +
                    "${TrainerScore.words(off)}\n" +
                    "Score: ${last?.points ?: 0} / 100" +
                    (if (r.right.timing != Match.Timing.SAME) "\n(This pair matches ${r.right.timing.words}.)" else "") +
                    "\nBPMs: deck 1 ${bpmText(r.playing.second.bpm)}, deck 2 ${bpmText(r.cueing.second.bpm)}"
            }
        }
        val rounds = collection?.trainer ?: emptyList()
        history.text = if (rounds.isEmpty()) "No rounds yet." else {
            val recent = rounds.takeLast(10)
            "${rounds.size} rounds. Last ${recent.size}: average ${recent.map { it.points }.average().toInt()} / 100.\n" +
                recent.reversed().joinToString("\n") { "${it.points}  ·  ${pct(it.yourPercent)} vs ${pct(it.rightPercent)}" }
        }
    }
}
