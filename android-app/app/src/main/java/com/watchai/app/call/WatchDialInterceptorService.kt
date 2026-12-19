package com.watchai.app.call

import android.net.Uri
import android.telecom.CallRedirectionService
import android.telecom.PhoneAccountHandle
import com.watchai.app.data.SettingsStore

/**
 * Intercepts a configured virtual dial code (default *999) when dialed from the watch's
 * native Contacts/Phone app, cancels the carrier call (zero phone charges), and launches
 * the local WatchAI voice session instead.
 */
class WatchDialInterceptorService : CallRedirectionService() {
    override fun onPlaceCall(
        handle: Uri,
        initialPhoneAccount: PhoneAccountHandle,
        allowInteractiveResponse: Boolean
    ) {
        val dialed = handle.schemeSpecificPart?.replace(" ", "")?.replace("-", "") ?: ""
        val target = SettingsStore(this).load().interceptDialNumber
            .replace(" ", "")
            .replace("-", "")

        if (target.isNotBlank() && dialed == target) {
            cancelCall()
            WatchAiSessionService.startCall(this)
        } else {
            placeCallUnmodified()
        }
    }
}
