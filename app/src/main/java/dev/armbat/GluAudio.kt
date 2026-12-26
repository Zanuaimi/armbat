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
            val track = GluTrack(original, buffer.size)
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

    // Glu writes one stereo PCM16 period from its listener. Its mixer already
    // clamps overlapping effects, so soften sharp edges before submission.
    // Keep the original bytes intact for the guest and the refill counters.
    private class GluTrack(original: AudioTrack, bytes: Int) : AudioTrack(
        original.audioAttributes, original.format, bytes * 2,
        AudioTrack.MODE_STREAM, original.audioSessionId
    ) {
        private val output = ByteArray(bytes)
        var softened = 0L
            private set

        private fun sample(data: ByteArray, i: Int) =
            (data[i].toInt() and 255) or (data[i + 1].toInt() shl 8)

        @Synchronized
        override fun write(data: ByteArray, offset: Int, size: Int): Int {
            if (offset != 0 || size != output.size || size > data.size)
                return super.write(data, offset, size)

            var changed = 0
            var i = 0
            while (i < size) {
                val value = sample(data, i)
                var result = value
                // Round the edges of saturated peaks with a 1:2:1 filter.
                // Step by a whole frame to keep left and right independent.
                if (i >= FRAME_BYTES && i + FRAME_BYTES < size) {
                    val prev = sample(data, i - FRAME_BYTES)
                    val next = sample(data, i + FRAME_BYTES)
                    if (saturated(prev) || saturated(value) || saturated(next))
                        result = (prev + 2 * value + next + 2) shr 2
                }
                // A quadratic knee above 80% gives flat peaks about 1 dB
                // of headroom without changing gain on quieter passages.
                val excess = kotlin.math.abs(result) - 26214
                if (excess > 0) {
                    val reduction = (excess * excess + 6554) / 13108
                    result += if (result < 0) reduction else -reduction
                }
                if (result != value) changed++
                output[i] = result.toByte()
                output[i + 1] = (result shr 8).toByte()
                i += 2
            }
            softened += changed
            return super.write(output, 0, size)
        }

        private fun saturated(value: Int) = value == 32767 || value == -32768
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
        private var lastSoftened = 0L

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
            val softened = (track as GluTrack).softened
            ArmbatLog.i(TAG, "audio: Glu calls=$calls maxGapUs=${gap / 1000} " +
                "maxRefillUs=${duration / 1000} head=${track.playbackHeadPosition} " +
                "underruns=${track.underrunCount} silent=$silent near=$near samples=$samples " +
                "softened=${softened - lastSoftened}")
            lastSoftened = softened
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
