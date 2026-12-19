package com.watchai.app.call

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.telecom.Connection
import android.telecom.ConnectionRequest
import android.telecom.ConnectionService
import android.telecom.DisconnectCause
import android.telecom.PhoneAccount
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.util.Log

/**
 * Optional self-managed Telecom ConnectionService.
 * If the watch requires an active call state to open HFP mic/speaker,
 * enabling "Telecom 虛擬通話模式" places a local self-managed call through this service.
 */
class WatchAiConnectionService : ConnectionService() {

    companion object {
        private const val TAG = "WatchAiConnService"
        private const val ACCOUNT_ID = "watch_ai_voice_account"

        @Volatile
        var activeConnection: WatchAiConnection? = null
            private set

        fun getPhoneAccountHandle(context: Context): PhoneAccountHandle {
            return PhoneAccountHandle(
                ComponentName(context, WatchAiConnectionService::class.java),
                ACCOUNT_ID
            )
        }

        fun registerPhoneAccount(context: Context) {
            try {
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                val handle = getPhoneAccountHandle(context)
                val account = PhoneAccount.builder(handle, "WatchAI 語音助手")
                    .setCapabilities(PhoneAccount.CAPABILITY_SELF_MANAGED)
                    .build()
                tm.registerPhoneAccount(account)
            } catch (e: Exception) {
                Log.w(TAG, "registerPhoneAccount failed: ${e.message}")
            }
        }

        fun placeVirtualCall(context: Context) {
            try {
                registerPhoneAccount(context)
                val tm = context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager
                val handle = getPhoneAccountHandle(context)
                val extras = Bundle().apply {
                    putParcelable(TelecomManager.EXTRA_INCOMING_CALL_ADDRESS, Uri.fromParts("tel", "999", null))
                }
                tm.addNewIncomingCall(handle, extras)
                SessionStateHolder.appendLog("Telecom 虛擬通話已發起")
            } catch (e: Exception) {
                Log.w(TAG, "placeVirtualCall failed: ${e.message}")
                SessionStateHolder.appendLog("Telecom 發起失敗：${e.message}")
            }
        }

        fun endVirtualCall() {
            activeConnection?.let { conn ->
                conn.setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
                conn.destroy()
                activeConnection = null
            }
        }
    }

    override fun onCreateIncomingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val conn = WatchAiConnection(applicationContext).apply {
            connectionProperties = Connection.PROPERTY_SELF_MANAGED
            audioModeIsVoip = true
            setCallerDisplayName("WatchAI", TelecomManager.PRESENTATION_ALLOWED)
            setActive()
        }
        activeConnection = conn
        return conn
    }

    override fun onCreateOutgoingConnection(
        connectionManagerPhoneAccount: PhoneAccountHandle?,
        request: ConnectionRequest?
    ): Connection {
        val conn = WatchAiConnection(applicationContext).apply {
            connectionProperties = Connection.PROPERTY_SELF_MANAGED
            audioModeIsVoip = true
            setCallerDisplayName("WatchAI", TelecomManager.PRESENTATION_ALLOWED)
            setActive()
        }
        activeConnection = conn
        return conn
    }

    class WatchAiConnection(private val ctx: Context) : Connection() {
        @Suppress("DEPRECATION")
        override fun onCallAudioStateChanged(state: android.telecom.CallAudioState?) {
            super.onCallAudioStateChanged(state)
            if (state != null &&
                (state.supportedRouteMask and android.telecom.CallAudioState.ROUTE_BLUETOOTH) != 0 &&
                state.route != android.telecom.CallAudioState.ROUTE_BLUETOOTH
            ) {
                setAudioRoute(android.telecom.CallAudioState.ROUTE_BLUETOOTH)
            }
        }

        override fun onDisconnect() {
            setDisconnected(DisconnectCause(DisconnectCause.LOCAL))
            destroy()
            activeConnection = null
            WatchAiSessionService.stopCall(ctx)
        }

        override fun onAbort() {
            onDisconnect()
        }
    }
}
