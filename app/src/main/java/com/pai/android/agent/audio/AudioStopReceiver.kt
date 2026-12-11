package com.pai.android.agent.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Кнопка «Стоп» в уведомлении записи. */
@AndroidEntryPoint
class AudioStopReceiver : BroadcastReceiver() {

    @Inject
    lateinit var recorder: AudioRecorder

    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action == ACTION_STOP) {
            recorder.stop()
        }
    }

    companion object {
        const val ACTION_STOP = "com.pai.android.action.AUDIO_STOP"
    }
}
