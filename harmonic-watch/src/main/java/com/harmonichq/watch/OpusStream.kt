package com.harmonichq.watch

import android.media.MediaCodec
import android.media.MediaFormat
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Turns an Ogg Opus recording into [to] as its bytes come, wherever they are cut. Android's own file reader needs the whole file.
 * A packet is decoded as soon as its last byte is here, without waiting for the rest of its Ogg page. It throws on what is no such recording.
 */
internal class OpusStream(private val to: Sound) {
    private var bytes = ByteArray(0)
    /** The open page's lengths that were not read yet. */
    private val segments = ArrayDeque<Int>()
    private val packet = ByteArrayOutputStream()
    private var codec: MediaCodec? = null
    private var packets = 0

    fun add(more: ByteArray) {
        bytes += more
        var at = 0
        while (true) {
            val left = bytes.size - at
            if (segments.isEmpty()) {
                if (left < HEADER) break
                check(String(bytes, at, 4, Charsets.US_ASCII) == "OggS") { "no Ogg page" }
                val count = bytes[at + HEADER - 1].toInt() and 255
                if (left < HEADER + count) break
                repeat(count) { segments += bytes[at + HEADER + it].toInt() and 255 }
                at += HEADER + count
                continue
            }
            val n = segments.first()
            if (left < n) break
            segments.removeFirst()
            packet.write(bytes, at, n)
            at += n
            // A length of 255 means the packet goes on.
            if (n < 255) {
                take(packet.toByteArray())
                packet.reset()
            }
        }
        bytes = bytes.copyOfRange(at, bytes.size)
        codec?.drain(5_000)
    }

    /** After the last byte: the decoder's last sound. */
    fun end() {
        val codec = checkNotNull(codec) { "no sound" }
        codec.queueInputBuffer(codec.input(), 0, 0, packets * PACKET_US, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        codec.drain(500_000)
        close()
    }

    fun close() {
        codec?.release()
        codec = null
    }

    /** The first packet says what the sound is, the second holds tags, and the rest are sound. */
    private fun take(p: ByteArray) {
        packets++
        if (packets == 1) codec = open(p)
        if (packets < 3) return
        codec!!.run {
            val i = input()
            getInputBuffer(i)!!.put(p)
            queueInputBuffer(i, 0, p.size, (packets - 3) * PACKET_US, 0)
            drain(0)
        }
    }

    private fun open(head: ByteArray): MediaCodec {
        check(head.size >= 19 && String(head, 0, 8, Charsets.US_ASCII) == "OpusHead") { "not Opus" }
        val skipped = (head[10].toLong() and 255) or (head[11].toLong() and 255 shl 8)
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, 48_000, head[9].toInt())
        format.setByteBuffer("csd-0", ByteBuffer.wrap(head))
        format.setByteBuffer("csd-1", nanos(skipped * 1_000_000_000 / 48_000))
        format.setByteBuffer("csd-2", nanos(80_000_000))
        return MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
            configure(format, null, null, 0)
            start()
        }
    }

    private fun nanos(n: Long) = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(n).apply { flip() }

    private fun MediaCodec.input(): Int {
        while (true) {
            val i = dequeueInputBuffer(10_000)
            if (i >= 0) return i
            drain(0)
        }
    }

    /** Takes what is decoded, until nothing more comes for [waitUs]. */
    private fun MediaCodec.drain(waitUs: Long) {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val i = dequeueOutputBuffer(info, waitUs)
            if (i == MediaCodec.INFO_TRY_AGAIN_LATER) return
            if (i < 0) continue
            val piece = ByteArray(info.size).also { getOutputBuffer(i)!!.get(it) }
            val made = outputFormat
            releaseOutputBuffer(i, false)
            to.add(resampled(piece, made.getInteger(MediaFormat.KEY_SAMPLE_RATE), made.getInteger(MediaFormat.KEY_CHANNEL_COUNT)))
            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
        }
    }

    /** [pcm] at [Sound.RATE] in one channel, by averaging samples: good enough for speech. */
    private fun resampled(pcm: ByteArray, rate: Int, channels: Int): ByteArray {
        val samples = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        val frames = pcm.size / 2 / channels
        val out = ByteBuffer.allocate((frames.toLong() * Sound.RATE / rate).toInt() * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until out.capacity() / 2) {
            val from = (i.toLong() * rate / Sound.RATE).toInt()
            val until = ((i + 1L) * rate / Sound.RATE).toInt().coerceIn(from + 1, frames)
            out.putShort((from * channels until until * channels).sumOf { samples[it].toInt() }.div((until - from) * channels).toShort())
        }
        return out.array()
    }

    private companion object {
        /** An Ogg page's header, up to the count of its lengths. */
        const val HEADER = 27
        const val PACKET_US = 20_000L
    }
}
