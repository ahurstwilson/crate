package app.crate.feature.studio

import android.content.Context
import android.net.Uri
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import app.crate.core.bugreport.AppInfo
import app.crate.core.storage.GrowingWav
import app.crate.core.storage.Project
import app.crate.core.storage.ProjectStore
import app.crate.core.storage.SafeFiles
import app.crate.core.storage.StorageFolder
import app.crate.feature.recorder.Recording
import app.crate.feature.recorder.RecordingStore
import app.crate.feature.recorder.Tracklist
import app.crate.feature.editor.EditRender
import app.crate.feature.editor.EditStore
import app.crate.feature.editor.SourceReader
import app.crate.feature.editor.Structure
import app.crate.feature.sampler.Decoder
import app.crate.feature.sampler.Kit
import app.crate.feature.sampler.KitStore
import app.crate.feature.sampler.Notes
import app.crate.feature.sampler.PadSettings
import app.crate.feature.sampler.SourceWav
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import kotlin.math.round

/**
 * Studio songs, kept as projects in the user's folder (see [Song]). Each clip's sound is copied
 * into the song's own audio folder, so the edits, kits and files it came from are never changed.
 * All calls touch storage: make them off the main thread.
 */
class SongStore(context: Context) {
    private val app = context.applicationContext
    private val projects = ProjectStore(app, StorageFolder(app), AppInfo.version(app))

    class Item(val handle: ProjectStore.Handle, val project: Project, val song: Song) {
        val folderName: String get() = handle.folderName
        val name: String get() = project.name
    }

    fun hasFolder(): Boolean = StorageFolder(app).root() != null

    fun create(name: String): Item {
        val song = Song()
        song.tracks += Track("Track 1")
        val (handle, project) = projects.create(name, Song.TOOL, song.toJson().toString())
        projects.audioDir(handle)
        Log.i(TAG, "Song made: ${handle.folderName}")
        return Item(handle, project, song)
    }

    /** Safe save, last 20 versions kept. The project lists every clip's sound file. */
    fun save(item: Item, song: Song): Item {
        // Music in a show plays straight from the recording: it isn't one of the song's own files.
        val files = song.tracks.flatMap { t -> t.clips.flatMap { it.files() } }.filter { !isRecording(it) }
        val all = (item.project.audioFiles + files).distinct()
        return Item(item.handle, projects.save(item.handle, item.project.copy(audioFiles = all, data = song.toJson().toString())), item.song)
    }

    fun rename(item: Item, name: String): Item {
        val (handle, project) = projects.rename(item.handle, item.project, name)
        return Item(handle, project, item.song)
    }

    fun open(folderName: String): Item? {
        val handle = projects.find(folderName) ?: return null
        val project = projects.open(handle)
        if (project.tool != Song.TOOL) return null
        return Item(handle, project, Song.fromData(project.data))
    }

    fun list(): List<Item> = projects.list().mapNotNull { handle ->
        runCatching {
            val project = projects.open(handle)
            if (project.tool != Song.TOOL) null else Item(handle, project, Song.fromData(project.data))
        }.onFailure { Log.e(TAG, "Couldn't read ${handle.folderName}", it) }.getOrNull()
    }.sortedByDescending { it.project.savedAt }

    fun clipUri(item: Item, file: String): Uri? {
        if (isRecording(file)) {
            val (folder, name) = file.removePrefix(REC).split('/', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            return projects.find(folder)?.dir?.findFile(ProjectStore.AUDIO)?.findFile(name)?.uri
        }
        return item.handle.dir.findFile(ProjectStore.AUDIO)?.findFile(file)?.uri
    }

    /** Opens a reader for each clip's sound (for playing). Missing files are left out (they play silence). */
    fun readers(item: Item, song: Song, into: MutableMap<String, SourceReader>) {
        for (file in song.tracks.flatMap { t -> t.clips.flatMap { it.files() } }.distinct()) {
            if (into.containsKey(file)) continue
            val uri = clipUri(item, file) ?: continue
            runCatching { into[file] = SourceReader.open(app, uri) }.onFailure { Log.e(TAG, "Couldn't open $file", it) }
        }
    }

    // ---------------------------------------------------------------- shows

    /** A show: a song with the show's settings and its Music and Voice tracks. */
    fun createShow(name: String): Item {
        val song = ShowSettings.newShow()
        val (handle, project) = projects.create(name, Song.TOOL, song.toJson().toString())
        projects.audioDir(handle)
        Log.i(TAG, "Show made: ${handle.folderName}")
        return Item(handle, project, song)
    }

    /** Something from the Recorder that can go in a show: a whole recording, or one track of its tracklist. */
    class ShowSource(val label: String, val detail: String, val part: ShowPlan.Part, val whole: Boolean)

    /**
     * Every finished recording, newest first: the whole of it, then each track of its tracklist
     * (from where the track starts to where the next one does). The evened-out copy is used if
     * there is one, as it's what you'd publish.
     */
    fun showSources(): List<ShowSource> {
        val list = ArrayList<ShowSource>()
        val recs = runCatching { RecordingStore(app).list() }.onFailure { Log.e(TAG, "Couldn't read the recordings", it) }.getOrDefault(emptyList())
        for (rec in recs) {
            val r = rec.recording
            if (r.state == Recording.RECORDING) continue
            val audio = rec.handle.dir.findFile(ProjectStore.AUDIO) ?: continue
            val fileName = r.levelledFile.takeIf { it.isNotEmpty() && audio.findFile(it) != null } ?: r.file
            val doc = audio.findFile(fileName) ?: continue
            val info = runCatching { SourceReader.open(app, doc.uri).use { it.info } }.getOrNull() ?: continue
            if (info.frames <= 0) continue
            val file = REC + rec.folderName + "/" + fileName
            val rate = info.sampleRate
            val totalMs = info.frames * 1000 / rate
            list += ShowSource(rec.name, "the whole recording · ${Tracklist.time(totalMs)}",
                ShowPlan.Part(rec.name, file, 0, info.frames, rate), true)
            val music = r.sorted().filter { it.isMusic }
            for ((i, e) in music.withIndex()) {
                val a = (e.atMs * rate / 1000).coerceIn(0, info.frames)
                val z = music.getOrNull(i + 1)?.let { (it.atMs * rate / 1000).coerceIn(a, info.frames) } ?: info.frames
                if (z - a < rate) continue
                val name = e.describe().ifBlank { "Track ${i + 1}" }
                list += ShowSource(name, "from ${rec.name} · ${Tracklist.time(e.atMs)} · ${Tracklist.time((z - a) * 1000 / rate)}",
                    ShowPlan.Part(name, file, a, z - a, rate), false)
            }
        }
        return list
    }

    /** A new voice take's file in the song's audio folder, ready to be written as it records. */
    fun newVoiceFile(item: Item, song: Song): DocumentFile {
        val audio = projects.audioDir(item.handle)
        var name = song.newFileName()
        while (audio.findFile(name) != null) name = song.newFileName()
        return audio.createFile("application/octet-stream", name) ?: throw IOException("Couldn't create $name")
    }

    /** Opens a file of the song's for writing (for recording a take into it). */
    fun openForWriting(file: DocumentFile) = app.contentResolver.openFileDescriptor(file.uri, "rw") ?: throw IOException("Couldn't open ${file.name}")

    // ---------------------------------------------------------------- new clips

    /** Writes a new sound file in the song's audio folder; [write] fills it. Returns its name. */
    private fun newSound(item: Item, song: Song, rate: Int, write: (GrowingWav) -> Unit): String {
        val audio = projects.audioDir(item.handle)
        // Never write over an older clip's sound (Undo can bring its clip back).
        var name = song.newFileName()
        while (audio.findFile(name) != null) name = song.newFileName()
        val file = audio.createFile("application/octet-stream", name) ?: throw IOException("Couldn't create $name")
        app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { pfd ->
            GrowingWav(FileOutputStream(pfd.fileDescriptor).channel, rate, 2).use { write(it) }
        }
        return file.name ?: name
    }

    /** A whole edit from the Editor, as it plays (its own tempo). */
    fun clipFromEdit(item: Item, song: Song, edit: EditStore.Item, progress: (Int) -> Unit): Clip {
        val e = edit.edit
        val uri = EditStore(app).sourceUri(edit) ?: throw IOException("The edit's sound file is missing")
        var frames = 0L
        val file = SourceReader.open(app, uri).use { src ->
            val render = EditRender(e, 2) { s, n -> src.read(s, n) }
            newSound(item, song, e.sampleRate) { wav ->
                var at = 0L
                while (at < render.length) {
                    val n = minOf(e.sampleRate.toLong(), render.length - at).toInt()
                    wav.write(render.render(at, n), n * 2)
                    at += n
                    progress((at * 100 / maxOf(1, render.length)).toInt())
                }
                frames = render.length
            }
        }
        return Clip(file, edit.name, e.sampleRate, frames, e.bpm, from = "edit")
    }

    /** One pad's slice from a kit, as it is (the pad's pitch and other settings aren't used yet). */
    fun clipFromPad(item: Item, song: Song, kit: KitStore.Item, pad: Int): Clip {
        val k = kit.kit
        val slice = k.slices().getOrNull(pad) ?: throw IOException("Pad ${Kit.padName(pad)} has no slice")
        val stereo = KitStore(app).loadSound(kit)
        val a = (slice.first * 2).toInt().coerceIn(0, stereo.size)
        val z = ((slice.last + 1) * 2).toInt().coerceIn(a, stereo.size)
        val part = stereo.copyOfRange(a, z)
        // 2 ms fades so it doesn't click.
        val fade = minOf(Kit.RATE / 500, part.size / 4)
        for (i in 0 until fade) {
            val g = i / fade.toFloat()
            part[i * 2] *= g; part[i * 2 + 1] *= g
            val j = part.size / 2 - 1 - i
            part[j * 2] *= g; part[j * 2 + 1] *= g
        }
        val file = newSound(item, song, Kit.RATE) { it.write(part, part.size) }
        // A slice cut on the beat knows its tempo; others play as they are.
        val bpm = if (k.cutBy == Kit.BEAT && k.bpm > 0) k.bpm else 0.0
        return Clip(file, "${kit.name} ${Kit.padName(pad)}", Kit.RATE, part.size / 2L, bpm, from = "kit")
    }

    /**
     * A sound file (MP3, WAV, FLAC…): its beat is found, and the clip starts on its first downbeat,
     * up to [MAX_FILE_MINUTES] long. If no clear beat is found, it plays as it is from the start.
     */
    fun clipFromFile(item: Item, song: Song, uri: Uri, progress: (String) -> Unit): Clip {
        val display = Decoder.displayName(app, uri)
        val tmp = File(app.cacheDir, "studio-source.wav")
        try {
            val src = if (SourceWav.isWav(app, uri)) uri else {
                Decoder.toWav(app, uri, tmp) { p -> progress("Reading the file… $p%") }
                Uri.fromFile(tmp)
            }
            return SourceReader.open(app, src).use { reader ->
                progress("Finding the beat…")
                val rate = reader.info.sampleRate
                val step = if (rate >= 44_100) 4 else 2
                val mono = reader.mono(step)
                val grid = Structure.grid(mono, rate / step, song.beatsPerBar)
                val sure = grid.sure >= 0.2 && grid.bpm in 50.0..200.0
                val bpm = if (sure) round(grid.bpm * 100) / 100 else 0.0
                val first = if (sure) (grid.firstBeat * step).coerceIn(0, reader.info.frames) else 0L
                val frames = minOf(reader.info.frames - first, MAX_FILE_MINUTES * 60L * rate)
                progress("Copying the sound…")
                val file = newSound(item, song, rate) { wav ->
                    var at = 0L
                    while (at < frames) {
                        val n = minOf(rate.toLong(), frames - at).toInt()
                        wav.write(reader.read(first + at, n), n * 2)
                        at += n
                    }
                }
                Clip(file, display.substringBeforeLast('.'), rate, frames, bpm, from = "file")
            }
        } finally {
            tmp.delete()
        }
    }

    // ---------------------------------------------------------------- pad patterns

    /** The kit's pads that a pattern can play: those with a slice (synth pads can't be in a pattern yet). */
    fun patternPads(kit: Kit): List<Int> = kit.slices().indices.filter { !kit.pads[it].isSynth }

    /**
     * A new, empty pad pattern (one bar) playing [pads] of [kit]. Each pad's sound, with its
     * settings worked in, is copied into the song's audio folder.
     */
    fun patternFromKit(item: Item, song: Song, kit: KitStore.Item, pads: List<Int>): Clip {
        val pattern = Pattern(bars = 1, kitFolder = kit.folderName, kitName = kit.name)
        pattern.rows = rowsFromKit(item, song, kit, pads, Pattern.stepsPerBar(song))
        return Clip("", "${kit.name} pattern", Song.RATE, 0, 0.0, from = "pattern", pattern = pattern)
    }

    /** A row for each of [pads] (with [steps] empty steps), each with its own copy of the pad's sound. */
    fun rowsFromKit(item: Item, song: Song, kit: KitStore.Item, pads: List<Int>, steps: Int): List<PatternRow> {
        val k = kit.kit
        val slices = k.slices()
        val stereo = KitStore(app).loadSound(kit)
        return pads.map { pad ->
            val slice = slices.getOrNull(pad) ?: throw IOException("Pad ${Kit.padName(pad)} has no slice")
            val s = k.pads[pad]
            if (s.isSynth) throw IOException("Pad ${Kit.padName(pad)} is a synth sound: patterns can't play those yet")
            val sound = PadSound.render(stereo, slice.first, slice.last + 1, s.pitch, s.volume, s.pan, s.reverse, s.attackMs, s.releaseMs, s.filter)
            val file = newSound(item, song, Kit.RATE) { it.write(sound, sound.size) }
            PatternRow(pad, Kit.padName(pad), file, sound.size / 2L, s.choke, steps = BooleanArray(steps))
        }
    }

    // ---------------------------------------------------------------- tunes

    /** A sound a tune can play: one of your kits' synth pads, or one of the synth sounds as it starts. */
    class TuneSource(val label: String, val from: String, val sound: PadSettings, val minor: Boolean)

    /**
     * Your kits' synth pads first (with their settings; if the kit's notes follow a record, the tune
     * does too), then the ten synth sounds as they start.
     */
    fun tuneSources(): List<TuneSource> {
        val list = ArrayList<TuneSource>()
        val kits = runCatching { KitStore(app).list() }.onFailure { Log.e(TAG, "Couldn't read the kits", it) }.getOrDefault(emptyList())
        for (kit in kits) for ((i, pad) in kit.kit.pads.withIndex()) {
            if (!pad.isSynth) continue
            val sound = PadSettings().also { it.copyFrom(pad) }
            val target = kit.kit.matchKey
            // A synth's home note is a C (key 0): move it to the record's, as Notes mode does.
            sound.pitch += Notes.shift(0, target)
            val name = "${kit.name}, pad ${Kit.padName(i)}"
            list += TuneSource("$name · ${PadSettings.synthName(pad.synth)}", name, sound, Notes.minor(0, target))
        }
        for ((kind, name) in PadSettings.SYNTHS) list += TuneSource("$name, as it starts", name, PadSettings().apply { useSynth(kind) }, false)
        return list
    }

    /** A new, empty tune (one bar) playing [source]. */
    fun tuneClip(source: TuneSource): Clip {
        val tune = Tune(PadSettings().also { it.copyFrom(source.sound) }, source.minor, source.from)
        return Clip("", "${source.from} tune", Song.RATE, 0, 0.0, from = "tune", pattern = Pattern(bars = 1, tune = tune))
    }

    /** Opens the kit a pattern came from, or null if it's gone. */
    fun kitFor(pattern: Pattern): KitStore.Item? = runCatching { KitStore(app).open(pattern.kitFolder) }.getOrNull()

    // ---------------------------------------------------------------- export

    /** Writes the whole mix as a 24-bit WAV in Exports/. Returns its file. */
    fun export(item: Item, song: Song, progress: (Int) -> Unit): DocumentFile {
        val root = StorageFolder(app).root() ?: throw IOException("No folder chosen")
        val exports = SafeFiles.folder(root, "Exports")
        val name = SafeFiles.safeName(item.name) + ".wav"
        exports.findFile(name)?.delete()
        val file = exports.createFile("application/octet-stream", name) ?: throw IOException("Couldn't create Exports/$name")
        val readers = HashMap<String, SourceReader>()
        try {
            readers(item, song, readers)
            val render = SongRender(song) { f, a, n -> readers[f]?.read(a, n) ?: FloatArray(n * 2) }
            if (render.length <= 0) throw IOException("The song is empty: add a clip first")
            app.contentResolver.openFileDescriptor(file.uri, "rw")!!.use { pfd ->
                GrowingWav(FileOutputStream(pfd.fileDescriptor).channel, Song.RATE, 2).use { wav ->
                    var at = 0L
                    while (at < render.length) {
                        val n = minOf(Song.RATE.toLong(), render.length - at).toInt()
                        wav.write(render.render(at, n), n * 2)
                        at += n
                        progress((at * 100 / render.length).toInt())
                    }
                }
            }
        } finally {
            readers.values.forEach { runCatching { it.close() } }
        }
        return file
    }

    companion object {
        const val TAG = "CrateStudio"
        const val MAX_FILE_MINUTES = 10
        /** A clip's file that is a recording, played where it is: "rec:<its folder>/<its file>". */
        const val REC = "rec:"

        fun isRecording(file: String) = file.startsWith(REC)
    }
}
