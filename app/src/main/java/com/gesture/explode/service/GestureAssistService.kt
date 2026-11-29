package com.gesture.explode.service

import android.service.voice.VoiceInteractionService

/**
 * Lightweight, 100% offline VoiceInteractionService declaration that enables users to assign
 * Gesture Explode as the system Digital Assistant (granting `LauncherApps.hasShortcutHostPermission()`
 * for dynamic app shortcuts without replacing the user's home launcher).
 */
class GestureAssistService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
        // Disable assist structure & screenshot context capture since this app is a pure local launcher/search tool.
        setDisabledShowContext(
            android.service.voice.VoiceInteractionSession.SHOW_WITH_ASSIST or
                android.service.voice.VoiceInteractionSession.SHOW_WITH_SCREENSHOT
        )
    }
}
