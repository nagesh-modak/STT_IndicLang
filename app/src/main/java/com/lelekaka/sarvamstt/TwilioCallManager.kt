package com.lelekaka.sarvamstt

import android.content.Context
import android.util.Log
import com.twilio.voice.Call
import com.twilio.voice.CallException
import com.twilio.voice.ConnectOptions
import com.twilio.voice.LogLevel
import com.twilio.voice.Voice

class TwilioCallManager(
    context: Context,
    private val listener: Listener,
) {
    interface Listener {
        fun onRinging()
        fun onConnected()
        fun onReconnecting()
        fun onReconnected()
        fun onDisconnected(message: String?)
        fun onFailure(message: String)
    }

    private val appContext = context.applicationContext
    private var activeCall: Call? = null

    init {
        if (BuildConfig.DEBUG) {
            Voice.setLogLevel(LogLevel.DEBUG)
            Log.d(TAG, "Twilio Voice SDK debug logging enabled")
        }
    }

    val isActive: Boolean
        get() = activeCall != null

    fun connect(accessToken: String, params: Map<String, String>) {
        if (activeCall != null) return

        Log.d(TAG, "Starting Twilio connection; parameterKeys=${params.keys.sorted()}")
        val connectOptions = ConnectOptions.Builder(accessToken)
            .params(params)
            .build()
        activeCall = Voice.connect(appContext, connectOptions, callListener)
    }

    fun disconnect() {
        val call = activeCall
        activeCall = null
        call?.disconnect()
    }

    private val callListener = object : Call.Listener {
        override fun onConnectFailure(call: Call, callException: CallException) {
            activeCall = null
            Log.e(
                TAG,
                "Connect failed: code=${callException.errorCode}, " +
                    "message=${callException.message}, explanation=${callException.explanation}",
                callException,
            )
            listener.onFailure(
                "Twilio ${callException.errorCode}: " +
                    (callException.message ?: "Could not start the voice call."),
            )
        }

        override fun onRinging(call: Call) {
            Log.d(TAG, "Call is ringing")
            listener.onRinging()
        }

        override fun onConnected(call: Call) {
            activeCall = call
            Log.d(TAG, "Call connected")
            listener.onConnected()
        }

        override fun onReconnecting(call: Call, callException: CallException) {
            Log.w(
                TAG,
                "Call reconnecting: code=${callException.errorCode}, " +
                    "message=${callException.message}",
            )
            listener.onReconnecting()
        }

        override fun onReconnected(call: Call) {
            Log.d(TAG, "Call reconnected")
            listener.onReconnected()
        }

        override fun onDisconnected(call: Call, callException: CallException?) {
            activeCall = null
            if (callException == null) {
                Log.d(TAG, "Call disconnected normally")
            } else {
                Log.e(
                    TAG,
                    "Call disconnected: code=${callException.errorCode}, " +
                        "message=${callException.message}, explanation=${callException.explanation}",
                    callException,
                )
            }
            listener.onDisconnected(
                callException?.let { "Twilio ${it.errorCode}: ${it.message}" },
            )
        }
    }

    private companion object {
        const val TAG = "TwilioCallManager"
    }
}
