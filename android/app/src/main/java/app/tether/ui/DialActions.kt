package app.tether.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.widget.Toast
import app.tether.R
import app.tether.TetherApp
import app.tether.data.Ussd
import app.tether.data.UssdCode
import app.tether.telecom.CallRegistry
import app.tether.telecom.CallScreen
import org.json.JSONObject

/** What a number typed on a dial pad does, for the phone's own dial pad screens (DialerActivity, PhoneActivity). */
object DialActions {
    /**
     * Sends [number] on [sub]: a dialer secret code (*#*#…#*#*) to the app that registered it, a carrier code (*123#) as a
     * USSD request whose answer shows in a dialog, anything else as a call. True when the number is used up (the pad
     * clears); false when the call could not be placed (the number stays so it can be tried again).
     */
    fun place(a: Activity, number: String, sub: Int?): Boolean {
        val n = number.trim()
        if (n.isEmpty()) return false
        CallScreen.secretCode(n)?.let { code ->
            runCatching { a.getSystemService(TelephonyManager::class.java).sendDialerSpecialCode(code) }
                .onFailure { Toast.makeText(a, a.getString(R.string.dial_failed, it.javaClass.simpleName), Toast.LENGTH_LONG).show() }
            return true
        }
        if (UssdCode.valid(n)) { ussd(a, n, sub); return true }
        val err = CallRegistry.dial(a, n, sub)
        if (err != null) { Toast.makeText(a, a.getString(R.string.dial_failed, err), Toast.LENGTH_LONG).show(); return false }
        return true
    }

    private fun ussd(a: Activity, code: String, sub: Int?) {
        val dialog = AlertDialog.Builder(a).setTitle(code).setMessage(R.string.ussd_waiting)
            .setPositiveButton(android.R.string.ok, null).show()
        Thread {
            val r: JSONObject = Ussd(a).send(code, sub)
            a.runOnUiThread {
                if (a.isFinishing) return@runOnUiThread
                dialog.setMessage(if (r.optBoolean("ok")) r.optString("text") else a.getString(R.string.ussd_failed) + "\n" + r.optString("err"))
            }
        }.start()
    }

    @SuppressLint("MissingPermission")
    fun voicemail(a: Activity) {
        val app = a.application as TetherApp
        val extras = Bundle()
        app.sims.accountFor(null)?.let { extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
        runCatching { a.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("voicemail", "", null), extras) }
            .onFailure { Toast.makeText(a, a.getString(R.string.dial_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show() }
    }
}
