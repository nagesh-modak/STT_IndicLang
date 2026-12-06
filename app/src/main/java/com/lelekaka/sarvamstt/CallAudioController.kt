package com.lelekaka.sarvamstt

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/** Routes the active VoIP call between the earpiece and the phone speaker. */
class CallAudioController(context: Context) {
    private val audioManager = context.applicationContext.getSystemService(AudioManager::class.java)

    var isSpeakerphoneOn: Boolean = false
        private set

    fun setSpeakerphone(enabled: Boolean): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (enabled) {
                val speaker = audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                } ?: return false
                if (!audioManager.setCommunicationDevice(speaker)) return false
            } else {
                audioManager.clearCommunicationDevice()
            }
        } else {
            @Suppress("DEPRECATION")
            run { audioManager.isSpeakerphoneOn = enabled }
        }
        isSpeakerphoneOn = enabled
        return true
    }

    fun reset() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.clearCommunicationDevice()
        } else {
            @Suppress("DEPRECATION")
            run { audioManager.isSpeakerphoneOn = false }
        }
        isSpeakerphoneOn = false
    }
}
