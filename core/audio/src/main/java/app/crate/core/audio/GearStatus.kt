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
            appendLine("Output delay (estimate): " + (p.outputDelayMs?.let { "%.1f ms".format(it) } ?: "unknown"))
            appendLine("Plays through: ${outputDevice ?: "device ${p.deviceId}"}")
            appendLine("Audio path: ${p.api}, " + (if (p.lowLatency) "low latency" else "NOT low latency") +
                ", " + (if (p.exclusive) "exclusive" else "shared"))
        } else {
            appendLine("Audio engine: couldn't open a stream" + (p?.let { " (error ${it.errorCode})" } ?: ""))
        }
        appendLine("Android's own setting: ${systemSampleRate ?: "?"} Hz, ${systemFramesPerBuffer ?: "?"} frames")
        problem?.let { appendLine("Problem: $it") }
    }.trimEnd()
}

class GearStatusReader(private val context: Context) {
    /** Takes about 0.3 s: call off the main thread. */
    fun read(): GearStatus {
        val audio = context.getSystemService(AudioManager::class.java)
        val usb = context.getSystemService(UsbManager::class.java)
        val problems = mutableListOf<String>()

        val usbDevices = runCatching {
            usb.deviceList.values.map { d ->
                val name = listOfNotNull(d.manufacturerName, d.productName).joinToString(" ").ifBlank { "Unknown device" }
                "$name (%04x:%04x)".format(d.vendorId, d.productId)
            }.sorted()
        }.getOrElse { problems += "USB list: ${it.message}"; emptyList() }

        fun describe(d: AudioDeviceInfo): String {
            val rates = d.sampleRates.takeIf { it.isNotEmpty() }?.joinToString("/") ?: "any"
            return "${d.productName} (${typeName(d.type)}, $rates Hz)"
        }
        val inputs = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).map(::describe)
        val outputs = audio.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map(::describe)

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
