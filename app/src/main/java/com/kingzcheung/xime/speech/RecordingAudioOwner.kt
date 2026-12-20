package com.kingzcheung.xime.speech

import android.media.AudioRecord

/** One recording session owns its microphone independently of the retained ASR model. */
internal class RecordingAudioOwner(
    initial: AudioRecord? = null,
    /** 释放录音前先放掉挂在它上面的音频效果（降噪/回声消除实验用），默认没有。 */
    private val onDispose: (AudioRecord) -> Unit = {},
) {
    private val lock = Any()
    private var record = initial
    private var closed = false

    fun acquire(factory: () -> AudioRecord?): AudioRecord? {
        synchronized(lock) {
            if (closed) return null
            record?.let { return it }
        }
        val created = factory() ?: return null
        return synchronized(lock) {
            if (closed) { dispose(created); null }
            else { record = created; created }
        }
    }

    fun start(onStarted: () -> Unit = {}): Boolean = synchronized(lock) {
        val current = record
        if (closed || current == null) return false
        if (current.recordingState != AudioRecord.RECORDSTATE_RECORDING) current.startRecording()
        // Complete capture startup before a concurrent close can restore the media volume.
        onStarted()
        true
    }

    fun close() = synchronized(lock) {
        closed = true
        val current = record
        record = null
        if (current != null) dispose(current)
    }

    private fun dispose(current: AudioRecord) {
        try { onDispose(current) } catch (_: Exception) { }
        try { current.stop() } catch (_: Exception) { }
        try { current.release() } catch (_: Exception) { }
    }
}
