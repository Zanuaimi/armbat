package dev.armbat

import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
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
            val buffer = field.declaringClass.getDeclaredField("m_PCMBuffer").apply {
                isAccessible = true
            }.get(owner) as? ByteArray ?: return
            if (buffer.size != period * 4 || buffer.any { it != 0.toByte() }) return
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
            check(track.bufferSizeInFrames >= period * 2)
            check(track.setStartThresholdInFrames(period) in 1..(period * 2))
            check(track.setPositionNotificationPeriod(period) == AudioTrack.SUCCESS)
            val listener = Refill(owner, field)
            track.setPlaybackPositionUpdateListener(listener, Handler(Looper.myLooper() ?: Looper.getMainLooper()))
            repeat(2) {
                check(track.write(buffer, 0, buffer.size, AudioTrack.WRITE_NON_BLOCKING) == buffer.size)
            }
            if (field.get(owner) !== original || original.playState != AudioTrack.PLAYSTATE_STOPPED) return
            seen[track] = true
            field.set(owner, track)
            pending = null
            original.release()
            ArmbatLog.i(TAG, "audio: Glu primed period=$period frames=${track.bufferSizeInFrames} " +
                "rate=${track.sampleRate} threshold=${track.startThresholdInFrames}")
        } catch (failure: Exception) {
            ArmbatLog.i(TAG, "audio: Glu setup failed ${failure.javaClass.simpleName}")
        } finally {
            pending?.release()
        }
    }

    private class Refill(
        private val owner: AudioTrack.OnPlaybackPositionUpdateListener,
        private val field: Field
    ) : AudioTrack.OnPlaybackPositionUpdateListener {
        private var last = 0L
        private var report = 0L
        private var gap = 0L
        private var duration = 0L
        private var calls = 0

        // A callback may already be queued when the guest destroys its player.
        private fun active(track: AudioTrack) =
            field.get(owner) === track && track.state == AudioTrack.STATE_INITIALIZED

        override fun onMarkerReached(track: AudioTrack) {
            if (active(track)) owner.onMarkerReached(track)
        }

        override fun onPeriodicNotification(track: AudioTrack) {
            if (!active(track)) return
            val now = SystemClock.elapsedRealtimeNanos()
            if (last != 0L) gap = maxOf(gap, now - last)
            last = now
            owner.onPeriodicNotification(track)
            duration = maxOf(duration, SystemClock.elapsedRealtimeNanos() - now)
            calls++
            if (now - report < 5_000_000_000L || !active(track)) return
            ArmbatLog.i(TAG, "audio: Glu calls=$calls maxGapUs=${gap / 1000} " +
                "maxRefillUs=${duration / 1000} head=${track.playbackHeadPosition} " +
                "underruns=${track.underrunCount}")
            report = now
            gap = 0
            duration = 0
            calls = 0
        }
    }
}
