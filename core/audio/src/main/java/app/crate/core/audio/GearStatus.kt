package app.crate.core.audio

import android.content.Context
import android.hardware.usb.UsbManager
import android.media.AudioDeviceInfo
import android.media.AudioManager

/** What's plugged in and how the audio is set up. Shown on the first screen and put in bug reports. */
data class GearStatus(
    val usbDevices: List<String>,
    val audioInputs: List<String>,
    val audioOutputs: List<String>,
    val probe: AudioEngine.Probe?,
    val outputDevice: String?,
    val systemSampleRate: String?,
    val systemFramesPerBuffer: String?,
    val problem: String?,
) {
    /** Plain-text version, one item per line. */
    fun describe(): String = buildString {
        appendLine("USB devices: " + usbDevices.ifEmpty { listOf("none") }.joinToString("; "))
        appendLine("Audio inputs: " + audioInputs.ifEmpty { listOf("none") }.joinToString("; "))
        appendLine("Audio outputs: " + audioOutputs.ifEmpty { listOf("none") }.joinToString("; "))
        val p = probe
        if (p != null && p.ok) {
            appendLine("Sample rate: ${p.sampleRate} Hz")
            appendLine("Buffer size: ${p.bufferSize} frames (burst ${p.framesPerBurst}, max ${p.bufferCapacity})")
            appendLine("Output delay (Android's estimate): " + (p.outputDelayMs?.let { "%.1f ms".format(it) } ?: "unknown"))
            appendLine("Plays through: ${outputDevice ?: "device ${p.deviceId}"}")
            appendLine("Audio path: ${p.api}, " + (if (p.lowLatency) "low latency" else "NOT low latency") +
                ", " + (if (p.exclusive) "exclusive" else "shared"))
        } else {
            appendLine("Audio engine: couldn't open a stream" + (p?.let { " (error ${it.errorCode})" } ?: ""))
        }
        appendLine("Round trip (measured): " + (AudioEngine.lastRoundTrip?.describe() ?: "not measured yet (Gear tests)"))
        appendLine("Android's own setting: ${systemSampleRate ?: "?"} Hz, ${systemFramesPerBuffer ?: "?"} frames")
        problem?.let { appendLine("Problem: $it") }
    }.trimEnd()
}

/** Picks the USB audio interface (the Scarlett 2i2) when one is plugged in. */
object AudioDevices {
    data class Choice(val input: AudioDeviceInfo?, val output: AudioDeviceInfo?) {
        val usb get() = input != null || output != null
        fun describe(): String = if (!usb) "No USB audio found: using the phone's own mic and speaker or headphones" else
            "Using: in ${input?.productName ?: "phone mic"}, out ${output?.productName ?: "phone"}"
    }

    private val USB = setOf(AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET)

    fun pick(context: Context): Choice {
        val audio = context.getSystemService(AudioManager::class.java)
        val input = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { it.type in USB }.maxByOrNull { it.channelCounts.maxOrNull() ?: 0 }
        val output = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { it.type in USB }.maxByOrNull { it.channelCounts.maxOrNull() ?: 0 }
        return Choice(input, output)
    }
}

private val HIDDEN_TYPES = setOf(
    AudioDeviceInfo.TYPE_TELEPHONY,
    AudioDeviceInfo.TYPE_BUILTIN_EARPIECE,
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE, // 24
    AudioDeviceInfo.TYPE_REMOTE_SUBMIX,        // 25
    28,                                        // echo reference (not public in the SDK)
    AudioDeviceInfo.TYPE_FM_TUNER,
    AudioDeviceInfo.TYPE_TV_TUNER,
    AudioDeviceInfo.TYPE_BUS,
)

class GearStatusReader(private val context: Context) {
    /** Takes about 0.3 s: call off the main thread. */
    fun read(): GearStatus {
        val audio = context.getSystemService(AudioManager::class.java)
        val usb = context.getSystemService(UsbManager::class.java)
        val problems = mutableListOf<String>()

        val usbDevices = runCatching {
            usb.deviceList.values.map { d ->
                val name = listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifBlank { "Unknown device" }
                // What the device offers the phone: sound, MIDI, a USB drive… Tells "not set up as audio" apart from "not seen".
                val offers = (0 until d.interfaceCount).map { d.getInterface(it) }.map { i ->
                    when (i.interfaceClass) {
                        1 -> if (i.interfaceSubclass == 3) "MIDI" else "sound"
                        8 -> "USB drive"
                        3 -> "buttons (HID)"
                        255 -> "maker-specific"
                        else -> "class ${i.interfaceClass}"
                    }
                }.distinct().joinToString("/").ifEmpty { "nothing listed" }
                "$name (${"%04x:%04x".format(d.vendorId, d.productId)}, offers: $offers)"
            }.sorted()
        }.getOrElse { problems += "USB list: ${it.message}"; emptyList() }

        val inputs = tidy(audio.getDevices(AudioManager.GET_DEVICES_INPUTS))
        // Seen on 11 Dec 2026: after the 2i2's Easy Start mode was switched off, the phone saw the 2i2 on
        // USB, offering sound, but Android didn't set it up for sound until the phone was restarted.
        val usbOffersSound = runCatching {
            usb.deviceList.values.any { d -> (0 until d.interfaceCount).any { d.getInterface(it).interfaceClass == 1 } }
        }.getOrDefault(false)
        val androidHasUsbAudio = audio.getDevices(AudioManager.GET_DEVICES_ALL).any {
            it.type == AudioDeviceInfo.TYPE_USB_DEVICE || it.type == AudioDeviceInfo.TYPE_USB_HEADSET
        }
        if (usbOffersSound && !androidHasUsbAudio) {
            problems += "a USB sound device is plugged in, but Android hasn't set it up for sound. " +
                "Unplug it and plug it back in; if that doesn't work, restart the phone with it plugged in."
        }
        val outputs = tidy(audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS))

        val probe = runCatching { AudioEngine.probe() }
            .getOrElse { problems += "Audio engine: ${it.message}"; null }
        val outputDevice = probe?.let { p ->
            audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.id == p.deviceId }
                ?.let { "${it.productName} (${typeName(it.type)})" }
        }

        return GearStatus(
            usbDevices = usbDevices,
            audioInputs = inputs,
            audioOutputs = outputs,
            probe = probe,
            outputDevice = outputDevice,
            systemSampleRate = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE),
            systemFramesPerBuffer = audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER),
            problem = problems.joinToString("; ").ifEmpty { null },
        )
    }

    /**
     * One line per real device: hides the phone's internal routes (call audio, echo reference,
     * remote submix and the like) and merges repeats, such as a USB device listed once per format.
     */
    private fun tidy(devices: Array<AudioDeviceInfo>): List<String> =
        devices.filter { it.type !in HIDDEN_TYPES }
            .groupBy { "${it.productName}|${typeName(it.type)}" }
            .map { (_, same) ->
                val d = same.first()
                val rates = same.flatMap { it.sampleRates.toList() }.distinct().sorted()
                val channels = same.flatMap { it.channelCounts.toList() }.maxOrNull()
                val detail = listOfNotNull(
                    typeName(d.type),
                    channels?.let { "$it ch" },
                    rates.takeIf { it.isNotEmpty() }?.let { r -> r.joinToString("/") { "${it / 1000}k" } },
                ).joinToString(", ")
                "${d.productName} ($detail)"
            }

    private fun typeName(type: Int): String = when (type) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "phone speaker"
        AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> "earpiece"
        AudioDeviceInfo.TYPE_BUILTIN_MIC -> "phone mic"
        AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio"
        AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
        AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB accessory"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "wired headphones"
        AudioDeviceInfo.TYPE_WIRED_HEADSET -> "wired headset"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
        AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_BLE_SPEAKER -> "Bluetooth"
        AudioDeviceInfo.TYPE_TELEPHONY -> "phone call"
        else -> "type $type"
    }
}
