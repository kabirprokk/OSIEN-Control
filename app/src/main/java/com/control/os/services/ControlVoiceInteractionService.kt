package com.control.os.services

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.service.voice.VoiceInteractionService
import android.service.voice.VoiceInteractionSession
import android.service.voice.VoiceInteractionSessionService
import com.control.os.VoiceOverlayActivity

/**
 * True Android Default Digital Assistant integration (same Android API Gemini uses).
 * Allows the user to select CONTROL in:
 *   Settings -> Apps -> Default Apps -> Digital Assistant App
 * Once selected, pressing & holding the Power/Side button or swiping from a bottom corner
 * launches CONTROL's translucent frosted-glass voice overlay over ANY app!
 */
class ControlVoiceInteractionService : VoiceInteractionService() {
    override fun onReady() {
        super.onReady()
    }
}

class ControlVoiceInteractionSessionService : VoiceInteractionSessionService() {
    override fun onNewSession(args: Bundle?): VoiceInteractionSession {
        return ControlVoiceInteractionSession(this)
    }
}

class ControlVoiceInteractionSession(private val ctx: Context) : VoiceInteractionSession(ctx) {
    override fun onShow(args: Bundle?, showFlags: Int) {
        super.onShow(args, showFlags)
        val overlayIntent = Intent(ctx, VoiceOverlayActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            putExtra("auto_listen", true)
        }
        ctx.startActivity(overlayIntent)
        hide()
    }
}
