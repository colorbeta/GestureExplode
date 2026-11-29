package com.gesture.explode.service

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.gesture.explode.MainActivity

/**
 * Opens the Gesture Explode search UI when the user invokes the system Digital Assistant gesture.
 */
class GestureAssistSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return GestureAssistSession(this)
    }

    private class GestureAssistSession(context: Context) : VoiceInteractionSession(context) {
        override fun onShow(args: Bundle?, showFlags: Int) {
            super.onShow(args, showFlags)
            val intent = Intent(context, MainActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            }
            try {
                startAssistantActivity(intent)
            } catch (_: Exception) {
                try {
                    context.startActivity(intent)
                } catch (_: Exception) {
                }
            }
            hide()
            finish()
        }
    }
}
