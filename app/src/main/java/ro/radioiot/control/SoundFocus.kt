package ro.radioiot.control

import android.media.AudioManager

/** What a player does when Android gives the sound to somebody else. */
enum class SoundFocus { NOTHING, WAIT, RESUME, STOP;
    companion object {
        /** [waiting]: silent only because Android asked for it. A short notification makes no call without words: Android lowers the volume and raises it again. */
        fun of(change: Int, playing: Boolean, waiting: Boolean) = when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> if (playing || waiting) STOP else NOTHING
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playing) WAIT else NOTHING
            AudioManager.AUDIOFOCUS_GAIN -> if (waiting && !playing) RESUME else NOTHING
            else -> NOTHING
        }
    }
}
