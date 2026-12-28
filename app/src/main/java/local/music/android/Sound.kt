// SPDX-License-Identifier: GPL-3.0-or-later
package local.music.android

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.TeeAudioProcessor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import local.music.core.Spectrum
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What the player knows about the sound itself. The screens are in the same process and simply look here. */
@OptIn(UnstableApi::class)
object Sound {
    /** For the equalizer; 0 when there is no player. */
    val session = MutableStateFlow(0)

    /** How the song that plays is written. */
    val format = MutableStateFlow<Format?>(null)

    /** How it goes out. */
    val output = MutableStateFlow<Output?>(null)

    /** Titles of songs that could not be played. */
    val failed = MutableSharedFlow<String>(extraBufferCapacity = 8)

    class Output(val encoding: Int, val rate: Int, val channels: Int, val offload: Boolean)

    /** Whether a screen shows the bars. Without one, nobody has to count them. */
    @Volatile var watched = false

    fun device(context: Context): AudioDeviceInfo? = context.getSystemService(AudioManager::class.java)
        .getAudioDevicesForAttributes(ATTRIBUTES.platformAudioAttributes).firstOrNull()

    val ATTRIBUTES: AudioAttributes = AudioAttributes.Builder().setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).setUsage(C.USAGE_MEDIA).build()

    /** The bars of the sound, each with the time it went by. */
    val bars = Bars()

    /** The usual way to play, with a look at the sound as it goes by. It needs no permission, unlike Android's own visualizer. */
    class Renderers(context: Context, float: Boolean) : DefaultRenderersFactory(context) {
        init {
            setEnableAudioFloatOutput(float)
        }

        override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioOutputPlaybackParams: Boolean): AudioSink =
            DefaultAudioSink.Builder(context).setEnableFloatOutput(enableFloatOutput).setEnableAudioOutputPlaybackParameters(enableAudioOutputPlaybackParams)
                .setAudioProcessors(arrayOf<AudioProcessor>(TeeAudioProcessor(bars))).build()
    }

    class Bars : TeeAudioProcessor.AudioBufferSink {
        private val spectrum = Spectrum(COUNT, SIZE)
        private var rate = 44_100
        private var channels = 2
        private var encoding = C.ENCODING_PCM_16BIT
        private val samples = FloatArray(SIZE)
        private var filled = 0
        private val past = ArrayDeque<Pair<Long, FloatArray>>()

        override fun flush(sampleRateHz: Int, channelCount: Int, encoding: Int) {
            rate = sampleRateHz
            channels = channelCount
            this.encoding = encoding
            filled = 0
            synchronized(past) { past.clear() }
        }

        override fun handleBuffer(buffer: ByteBuffer) {
            if (!watched || channels == 0) return
            val sound = buffer.order(ByteOrder.nativeOrder())
            val bytes = if (encoding == C.ENCODING_PCM_FLOAT) 4 else 2
            if (encoding != C.ENCODING_PCM_FLOAT && encoding != C.ENCODING_PCM_16BIT) return
            while (sound.remaining() >= bytes * channels) {
                var sum = 0f
                repeat(channels) { sum += if (bytes == 4) sound.getFloat() else sound.getShort() / 32768f }
                samples[filled++] = sum / channels
                if (filled == SIZE) {
                    filled = 0
                    val now = System.nanoTime() / 1_000_000
                    val heights = spectrum.of(samples, rate)
                    synchronized(past) {
                        past += now to heights
                        while (past.size > 60) past.removeFirst()
                    }
                }
            }
        }

        /** What is heard now went by a little earlier, as the sound waits before it goes out. */
        fun now(): FloatArray? {
            val heard = System.nanoTime() / 1_000_000 - DELAY
            return synchronized(past) { past.lastOrNull { it.first <= heard }?.takeIf { heard - it.first < 400 }?.second }
        }
    }

    const val COUNT = 24
    private const val SIZE = 1024
    private const val DELAY = 250
}
