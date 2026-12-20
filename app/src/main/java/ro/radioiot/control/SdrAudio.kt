package ro.radioiot.control

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

class SdrAudio {
    private val hz=48000
    private val buffer=AudioTrack.getMinBufferSize(hz,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
    private val track=AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(hz).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(maxOf(buffer*2,19200)).setTransferMode(AudioTrack.MODE_STREAM).build()
    init { try{check(track.state==AudioTrack.STATE_INITIALIZED){"AudioTrack neinițializat"};track.play()}catch(e:Exception){track.release();throw e} }
    fun write(samples:ShortArray){if(samples.isNotEmpty()){val n=track.write(samples,0,samples.size,AudioTrack.WRITE_NON_BLOCKING);check(n>=0){"AudioTrack write: $n"}} }
    fun close(){runCatching{track.pause()};runCatching{track.flush()};runCatching{track.release()}}
}
