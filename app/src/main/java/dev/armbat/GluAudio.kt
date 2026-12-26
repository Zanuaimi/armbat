package dev.armbat

import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import java.lang.reflect.Field
import java.util.Collections
import java.util.WeakHashMap

/**
 * Glu primes one silent block and refills from its position listener. With a
 * notification period equal to that block the queue is empty by the time
 * the mixer starts. Keep one more period queued, without changing how many
 * frames the guest produces per callback.
 */
internal object GluAudio {
    private const val TAG = "Armbat"
    private const val FRAME_BYTES = 4
    private const val REPORT_NS = 5_000_000_000L
    private val seen = Collections.synchronizedMap(WeakHashMap<AudioTrack, Boolean>())

    fun prepare(owner: Any, field: Field, original: AudioTrack) {
        if (field.name != "m_PCMMediaPlayer" ||
            field.declaringClass.name != "com.glu.platform.android.GluPlatformActivity" ||
            owner !is AudioTrack.OnPlaybackPositionUpdateListener ||
            seen.containsKey(original)) return

        var pending: AudioTrack? = null
        try {
            if (original.state != AudioTrack.STATE_INITIALIZED ||
                original.playState != AudioTrack.PLAYSTATE_STOPPED ||
                original.playbackHeadPosition != 0 || original.notificationMarkerPosition != 0 ||
                original.audioFormat != AudioFormat.ENCODING_PCM_16BIT ||
                original.channelCount != 2 || original.sampleRate != 22050) return
            val period = original.positionNotificationPeriod
            if (period !in 1..original.sampleRate || field.get(owner) !== original) return
            val pcm = field.declaringClass.getDeclaredField("m_PCMBuffer").apply {
                isAccessible = true
            }
            val buffer = pcm.get(owner) as? ByteArray ?: return
            if (buffer.size != period * FRAME_BYTES || buffer.any { it != 0.toByte() }) return
            if (seen.put(original, true) != null) return

            // The constructor fixes capacity. Prepare the replacement before
            // publishing it so a short write leaves the guest's track intact.
            val track = AudioTrack.Builder()
                .setAudioAttributes(original.audioAttributes)
                .setAudioFormat(original.format)
                .setSessionId(original.audioSessionId)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(buffer.size * 2)
                .build()
            pending = track
            check(track.bufferSizeInFrames >= period * 2) { "capacity" }
            val threshold = track.setStartThresholdInFrames(period)
            check(threshold in 1..(period * 2)) { "threshold=$threshold" }
            // Use the same default callback looper as Glu's original track.
            track.setPlaybackPositionUpdateListener(Refill(owner, field, pcm))
            val result = track.setPositionNotificationPeriod(period)
            check(result == AudioTrack.SUCCESS) { "period result=$result" }

            // Do not reuse the guest's writable buffer for startup silence.
            val silence = ByteArray(buffer.size * 2)
            var offset = 0
            while (offset < silence.size) {
                val written = track.write(silence, offset, silence.size - offset,
                    AudioTrack.WRITE_NON_BLOCKING)
                check(written > 0 && written % FRAME_BYTES == 0) { "prime=$written at $offset" }
                offset += written
            }
            if (field.get(owner) !== original || pcm.get(owner) !== buffer ||
                original.state != AudioTrack.STATE_INITIALIZED ||
                original.playState != AudioTrack.PLAYSTATE_STOPPED ||
                original.playbackHeadPosition != 0 || original.positionNotificationPeriod != period ||
                original.notificationMarkerPosition != 0 || buffer.any { it != 0.toByte() }) return
            seen[track] = true
            field.set(owner, track)
            pending = null
            // Publication succeeded. Cleanup must not roll back the new track.
            try {
                original.release()
            } catch (failure: IllegalStateException) {
                ArmbatLog.i(TAG, "audio: Glu original already released")
            }
            ArmbatLog.i(TAG, "audio: Glu primed period=$period frames=${track.bufferSizeInFrames} " +
                "rate=${track.sampleRate} periodUs=${period * 1_000_000L / track.sampleRate} " +
                "threshold=$threshold")
        } catch (failure: Exception) {
            ArmbatLog.i(TAG, "audio: Glu setup failed ${failure.javaClass.simpleName}: " +
                "${failure.message}")
        } finally {
            pending?.release()
        }
    }

    private class Refill(
        private val owner: AudioTrack.OnPlaybackPositionUpdateListener,
        private val field: Field,
        private val pcm: Field
    ) : AudioTrack.OnPlaybackPositionUpdateListener {
        private var last = 0L
        private var report = 0L
        private var silent = 0
        private var near = 0L
        private var samples = 0L
        private var gap = 0L
        private var duration = 0L
        private var calls = 0

        // A callback may already be queued when the guest destroys its player.
        private fun active(track: AudioTrack) =
            field.get(owner) === track && track.state == AudioTrack.STATE_INITIALIZED &&
                track.playState == AudioTrack.PLAYSTATE_PLAYING && pcm.get(owner) != null

        override fun onMarkerReached(track: AudioTrack) {
            if (active(track)) owner.onMarkerReached(track)
        }

        override fun onPeriodicNotification(track: AudioTrack) {
            if (!active(track)) return
            val now = SystemClock.elapsedRealtimeNanos()
            if (report == 0L) report = now
            if (last != 0L) gap = maxOf(gap, now - last)
            last = now
            owner.onPeriodicNotification(track)
            duration = maxOf(duration, SystemClock.elapsedRealtimeNanos() - now)
            // Glu leaves the just-submitted stereo PCM16 block in this array.
            // Count samples only, without copying or logging audio data.
            val data = pcm.get(owner) as? ByteArray ?: return
            var quiet = true
            var i = 0
            while (i + 1 < data.size) {
                val sample = (data[i].toInt() and 255) or (data[i + 1].toInt() shl 8)
                if (sample != 0) quiet = false
                if (sample >= 32440 || sample <= -32440) near++
                i += 2
            }
            samples += data.size / 2
            if (quiet) silent++
            calls++
            if (now - report < REPORT_NS || !active(track)) return
            ArmbatLog.i(TAG, "audio: Glu calls=$calls maxGapUs=${gap / 1000} " +
                "maxRefillUs=${duration / 1000} head=${track.playbackHeadPosition} " +
                "underruns=${track.underrunCount} silent=$silent near=$near samples=$samples")
            report = now
            gap = 0
            duration = 0
            silent = 0
            near = 0
            samples = 0
            calls = 0
        }
    }
}
