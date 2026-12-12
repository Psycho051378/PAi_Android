package com.pai.android.agent.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.pai.android.worker.MeetingProtocolWorker
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/** Кнопка «Стоп» в уведомлении записи. */
@AndroidEntryPoint
class AudioStopReceiver : BroadcastReceiver() {

    @Inject
    lateinit var recorder: AudioRecorder

    @Inject
    lateinit var audioSkill: AudioSkill

    override fun onReceive(context: Context?, intent: Intent?) {
        when (intent?.action) {
            ACTION_STOP -> recorder.stop()
            ACTION_MEETING_STOP -> {
                val finish = audioSkill.stopMeetingFromUi()
                if (finish != null && context != null) {
                    MeetingProtocolWorker.enqueue(context, finish.path, finish.language)
                }
            }
        }
    }

    companion object {
        const val ACTION_STOP = "com.pai.android.action.AUDIO_STOP"
        const val ACTION_MEETING_STOP = "com.pai.android.action.AUDIO_MEETING_STOP"
    }
}
