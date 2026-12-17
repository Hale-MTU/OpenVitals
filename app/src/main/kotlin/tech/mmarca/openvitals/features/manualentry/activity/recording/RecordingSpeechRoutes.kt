package tech.mmarca.openvitals.features.manualentry.activity.recording

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat

/** Observe route loss without setting the global route or promising headphone-only playback. */
internal class RecordingSpeechRoutes(private val context: Context, private val invalidated: (Boolean) -> Unit) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var outputs = snapshot()
    private var closed = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (!closed && intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) invalidated(true)
        }
    }
    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<AudioDeviceInfo>) = check()
        override fun onAudioDevicesRemoved(removedDevices: Array<AudioDeviceInfo>) =
            check(removedDevices.filter { it.isSink }.map { it.output() }.toSet())
    }

    init {
        ContextCompat.registerReceiver(
            context, receiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        try {
            manager?.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))
        } catch (error: RuntimeException) {
            context.unregisterReceiver(receiver)
            throw error
        }
    }

    fun check(removed: Set<RecordingOutput> = emptySet()) {
        if (closed) return
        val current = runCatching(::snapshot).getOrElse {
            invalidated(true)
            return
        }
        val previous = outputs
        outputs = current
        previous.changeTo(current, removed)?.let { invalidated(it == RecordingOutputChange.LOST) }
    }

    fun close() {
        closed = true
        manager?.unregisterAudioDeviceCallback(callback)
        context.unregisterReceiver(receiver)
    }

    private fun snapshot(): RecordingOutputs {
        val connected = manager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty().map { it.output() }.toSet()
        val routed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) runCatching {
            manager?.getAudioDevicesForAttributes(RecordingSpeechAttributes)
                ?.map { RecordingOutput(it.type, it.address) }?.toSet()?.takeIf { it.isNotEmpty() }
        }.getOrNull() else null
        return RecordingOutputs(connected, routed)
    }

    private fun AudioDeviceInfo.output() = RecordingOutput(
        type, if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) address else id.toString(),
    )
}

internal data class RecordingOutput(val type: Int, val address: String) {
    val isHeadphones: Boolean get() = when (type) {
        AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET,
        AudioDeviceInfo.TYPE_HEARING_AID -> true
        else -> false
    }
}

internal enum class RecordingOutputChange { CHANGED, LOST }

internal data class RecordingOutputs(val connected: Set<RecordingOutput>, val routed: Set<RecordingOutput>?) {
    fun changeTo(current: RecordingOutputs, removed: Set<RecordingOutput>): RecordingOutputChange? {
        val previousRoute = routed
        val nextRoute = current.routed
        if (previousRoute != null && nextRoute != null) {
            val disappeared = (connected - current.connected) + removed
            if (previousRoute.any { it in disappeared || (it.isHeadphones && it !in nextRoute) }) return RecordingOutputChange.LOST
            return RecordingOutputChange.CHANGED.takeIf { previousRoute != nextRoute }
        }
        if (((connected - current.connected) + removed).any { it.isHeadphones }) return RecordingOutputChange.LOST
        return RecordingOutputChange.CHANGED.takeIf { connected != current.connected }
    }
}

private val RecordingSpeechAttributes by lazy {
    AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
}
