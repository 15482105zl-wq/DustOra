package com.kingzcheung.xime.update

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * 分块下载按块封顶：服务器给的字节超过这一块声明的大小，立刻中断，
 * 超出的那一读不落盘、后面的也不再读（不再只按整包剩余量算）。
 */
class AppUpdaterChunkDownloadTest {

    /** 每次最多给 [perRead] 字节的假流，记下读了几次。 */
    private class FakeStream(private val data: ByteArray, private val perRead: Int) : InputStream() {
        var reads = 0
            private set
        private var pos = 0

        override fun read(): Int = if (pos >= data.size) -1 else data[pos++].toInt() and 0xFF

        override fun read(buffer: ByteArray): Int {
            reads++
            if (pos >= data.size) return -1
            val count = minOf(perRead, buffer.size, data.size - pos)
            data.copyInto(buffer, 0, pos, pos + count)
            pos += count
            return count
        }
    }

    @Test
    fun exactChunkSizeCopiesFully() {
        val data = byteArrayOf(1, 2, 3, 4)
        val out = ByteArrayOutputStream()
        val written = AppUpdater.copyCappedChunk(FakeStream(data, perRead = 3), out, chunkSizeBytes = 4)
        assertEquals(4L, written)
        assertArrayEquals(data, out.toByteArray())
    }

    @Test
    fun singleReadOverDeclaredChunkSizeThrowsBeforeWriting() {
        val out = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            AppUpdater.copyCappedChunk(
                FakeStream(ByteArray(10) { it.toByte() }, perRead = 10), out, chunkSizeBytes = 4,
            )
        }
        assertEquals(0, out.size())
    }

    @Test
    fun crossingDeclaredChunkSizeMidStreamStopsImmediately() {
        // 声明 4 字节，流每次给 3 字节：第二读就超了，立刻抛，
        // 超出的那一读不落盘，第三读根本不发生。
        val stream = FakeStream(ByteArray(9) { it.toByte() }, perRead = 3)
        val out = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            AppUpdater.copyCappedChunk(stream, out, chunkSizeBytes = 4)
        }
        assertEquals(3, out.size())
        assertEquals(2, stream.reads)
    }

    @Test
    fun shorterThanDeclaredCopiesWhatArrived() {
        // 没下满不在这里判（拼块前另有大小校验），只保证不超。
        val out = ByteArrayOutputStream()
        val written = AppUpdater.copyCappedChunk(
            FakeStream(byteArrayOf(7, 8), perRead = 2), out, chunkSizeBytes = 4,
        )
        assertEquals(2L, written)
        assertArrayEquals(byteArrayOf(7, 8), out.toByteArray())
    }
}
