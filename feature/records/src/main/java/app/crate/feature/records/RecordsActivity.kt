package app.crate.feature.records

import android.app.AlertDialog
import android.content.Intent
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** Records' first screen: your collection, search, sort by BPM, and the way into Discogs, the pitch guide and the trainer. */
class RecordsActivity : RecordsScreen() {
    private enum class View2 { RECORDS, TRACKS_BY_BPM }

    private var mode = View2.RECORDS
    private var query = ""
    private var minBpm: Double? = null
    private var maxBpm: Double? = null

    private lateinit var summary: TextView
    private lateinit var importLine: TextView
    private lateinit var importButton: android.widget.Button
    private lateinit var modeButton: android.widget.Button
    private lateinit var bpmRow: View
    private lateinit var list: ListView
    private var rows: List<Any> = emptyList()

    private val adapter = object : BaseAdapter() {
        override fun getCount() = rows.size
        override fun getItem(p: Int) = rows[p]
        override fun getItemId(p: Int) = p.toLong()
        override fun getView(p: Int, convert: View?, parent: ViewGroup?): View {
            val tv = (convert as? TextView) ?: text().apply { setPadding(dp(4), dp(10), dp(4), dp(10)) }
            tv.text = when (val item = rows[p]) {
                is Record -> recordLine(item)
                is Pair<*, *> -> trackLine(item.first as Record, item.second as Track)
                else -> ""
            }
            return tv
        }
    }

    override fun build(): View {
        summary = text(alpha = 0.75f)
        importLine = text(size = 14f)
        importButton = button("Stop") {
            when {
                BulkLookup.running -> BulkLookup.stop()
                DiscogsImport.running -> DiscogsImport.stop()
                else -> startImport(refreshAll = false)
            }
            refresh()
        }
        modeButton = button("") {
            mode = if (mode == View2.RECORDS) View2.TRACKS_BY_BPM else View2.RECORDS
            refresh()
        }
        val search = EditText(this).apply {
            hint = "Search"
            setSingleLine()
            addTextChangedListener(afterChange { query = it; refresh() })
        }
        bpmRow = row(
            text("BPM from "), weighted(numberField("e.g. 118") { minBpm = it; refresh() }),
            text(" to "), weighted(numberField("e.g. 124") { maxBpm = it; refresh() }),
        )
        list = ListView(this).apply {
            adapter = this@RecordsActivity.adapter
            clipToPadding = false
            setPadding(0, 0, 0, dp(96)) // room for the bug button
            setOnItemClickListener { _, _, p, _ ->
                when (val item = rows[p]) {
                    is Record -> open(item, null)
                    is Pair<*, *> -> open(item.first as Record, item.second as Track)
                    else -> Unit
                }
            }
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val header = column(
            16,
            title("Records"),
            summary,
            row(weighted(button("Pitch guide") { startActivity(Intent(this, PitchGuideActivity::class.java)) }),
                weighted(button("Trainer") { startActivity(Intent(this, TrainerActivity::class.java)) }),
                weighted(button("Discogs") { discogsDialog() })),
            row(weighted(importLine, 3f), importButton),
            row(weighted(search, 2f), modeButton),
            bpmRow,
        )
        header.setPadding(dp(16), dp(16), dp(16), 0)
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(header)
            addView(list)
            list.setPadding(dp(16), 0, dp(16), dp(96))
        }
    }

    override fun refresh() {
        val c = collection
        if (c == null) {
            summary.text = "Couldn't open your records: ${RecordsRepo.loadError}"
            return
        }
        val tracks = c.allTracks()
        val tapped = tracks.count { it.second.bpm > 0 }
        summary.text = buildString {
            append("${c.records.size} records · ${tracks.size} tracks · $tapped with a BPM")
            RecordsRepo.lastSaveError?.let { append("\n⚠ Couldn't save: $it") }
        }
        val status = DiscogsImport.status
        importLine.text = when {
            BulkLookup.running || (BulkLookup.status.isNotBlank() && !DiscogsImport.running) -> BulkLookup.status
            status.isNotBlank() -> status
            c.records.isEmpty() -> "Tap Discogs to bring in your collection."
            else -> ""
        }
        importLine.visibility = if (importLine.text.isBlank()) View.GONE else View.VISIBLE
        val busy = DiscogsImport.running || BulkLookup.running
        importButton.text = if (busy) "Stop" else "Carry on"
        importButton.visibility = if (busy || (DiscogsImport.canCarryOn && !BulkLookup.running && BulkLookup.status.isBlank())) View.VISIBLE else View.GONE
        // Keep the screen on while importing, as a second safeguard.
        if (busy) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)

        modeButton.text = if (mode == View2.RECORDS) "Tracks by BPM" else "Records A–Z"
        bpmRow.visibility = if (mode == View2.TRACKS_BY_BPM) View.VISIBLE else View.GONE
        rows = when (mode) {
            View2.RECORDS -> c.records
                .filter { query.isBlank() || matches(query, it, null) || it.tracks.any { t -> matches(query, it, t) } }
                .sortedWith(compareBy({ it.artist.lowercase().removePrefix("the ") }, { it.title.lowercase() }))
            View2.TRACKS_BY_BPM -> tracks
                .filter { (_, t) -> t.bpm > 0 && (minBpm == null || t.bpm >= minBpm!!) && (maxBpm == null || t.bpm <= maxBpm!!) }
                .filter { (r, t) -> query.isBlank() || matches(query, r, t) }
                .sortedBy { it.second.bpm }
        }
        adapter.notifyDataSetChanged()
    }

    private fun recordLine(r: Record): String = buildString {
        append(r.artist).append(" – ").append(r.title)
        append("\n")
        val bits = ArrayList<String>()
        if (r.year > 0) bits.add(r.year.toString())
        r.speed?.let { bits.add("${it.label} rpm") }
        if (r.tracklistLoaded) bits.add("${r.tracks.size} tracks") else bits.add("tracklist not loaded yet")
        if (r.tappedCount > 0) bits.add("${r.tappedCount} with a BPM")
        if (!r.inDiscogs) bits.add("no longer in your Discogs collection")
        append(bits.joinToString(" · "))
    }

    private fun open(r: Record, t: Track?) {
        val i = if (t == null) Intent(this, RecordActivity::class.java)
        else Intent(this, TrackActivity::class.java).putExtra(TrackActivity.TRACK, r.tracks.indexOf(t))
        startActivity(i.putExtra(RecordActivity.RECORD, r.instanceId))
    }

    private fun discogsDialog() {
        val vault = TokenVault(this)
        val c = collection ?: return
        val info = text(buildString {
            append(
                if (vault.hasToken) "Your Discogs token is saved on this phone (encrypted)."
                else "Paste your Discogs personal access token. Find it on discogs.com: Settings → Developers → Generate new token.",
            )
            if (c.discogsUser.isNotBlank()) append("\nConnected as ${c.discogsUser}.")
            if (c.lastImport > 0) append("\nLast import: ${java.text.SimpleDateFormat("d MMM yyyy, HH:mm", java.util.Locale.UK).format(java.util.Date(c.lastImport))}.")
            append("\n\nImport brings in every record and its tracklist. Discogs allows about one record a second, so a big collection takes a while the first time. You can use the app meanwhile; if it stops, Import carries on where it left off. Your BPMs are never overwritten.")
        }, size = 14f)
        val field = EditText(this).apply {
            hint = if (vault.hasToken) "New token (leave empty to keep the saved one)" else "Token"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val box = column(20, info, field)
        AlertDialog.Builder(this)
            .setTitle("Discogs")
            .setView(box)
            .setPositiveButton("Import") { _, _ ->
                val token = field.text.toString().trim()
                if (token.isNotEmpty()) vault.save(token)
                if (!vault.hasToken) return@setPositiveButton
                startImport(refreshAll = false)
            }
            .setNeutralButton("More") { _, _ -> moreDialog(vault) }
            .setNegativeButton("Close", null)
            .show()
    }

    /** Starts the import, first asking to show its progress notification (Android 13 and later ask once). */
    private fun startImport(refreshAll: Boolean) {
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        DiscogsImport.start(this, refreshAll)
        refresh()
    }

    private fun startLookup() {
        if (DiscogsImport.running) {
            android.widget.Toast.makeText(this, "Wait for the Discogs import to finish first", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        if (checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        BulkLookup.start(this)
        refresh()
    }

    private fun getSongDialog() {
        val vault = TokenVault(this, TokenVault.GETSONGBPM)
        val field = EditText(this).apply {
            hint = if (vault.hasToken) "New key (leave empty to keep the saved one)" else "API key"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setSingleLine()
        }
        val info = text(
            (if (vault.hasToken) "Your GetSongBPM key is saved on this phone (encrypted).\n\n" else "") +
                "GetSongBPM gives BPMs and keys for many tracks. Get a free key at getsongbpm.com/api: it asks for an email and a web address where you credit them; " +
                "use a link to getsongbpm.com itself if you have no site. Crate shows \"BPM data from GetSongBPM.com\" where it uses them.",
            size = 14f,
        )
        AlertDialog.Builder(this)
            .setTitle("GetSongBPM")
            .setView(column(20, info, field))
            .setPositiveButton("Save") { _, _ ->
                val k = field.text.toString().trim()
                if (k.isNotEmpty()) vault.save(k)
            }
            .setNeutralButton("Forget key") { _, _ -> vault.clear() }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun moreDialog(vault: TokenVault) {
        AlertDialog.Builder(this)
            .setTitle("Discogs: more")
            .setItems(arrayOf(
                "Look up BPMs online for tracks without one",
                "GetSongBPM key (finds more BPMs, and keys)",
                "Re-read every tracklist (keeps your BPMs)",
                "Forget the saved Discogs token",
            )) { _, which ->
                when (which) {
                    0 -> startLookup()
                    1 -> getSongDialog()
                    2 -> if (vault.hasToken) startImport(refreshAll = true)
                    3 -> { vault.clear(); android.widget.Toast.makeText(this, "Token forgotten", android.widget.Toast.LENGTH_SHORT).show() }
                }
                refresh()
            }
            .show()
    }
}
