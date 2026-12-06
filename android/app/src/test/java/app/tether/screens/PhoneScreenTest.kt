package app.tether.screens

import android.content.Intent
import android.provider.CallLog
import android.telecom.TelecomManager
import android.widget.EditText
import app.tether.R
import app.tether.screens.PhoneFixture.ADA
import app.tether.screens.PhoneFixture.BOB
import app.tether.screens.PhoneFixture.LogRow
import app.tether.screens.PhoneFixture.app
import app.tether.screens.Screens.has
import app.tether.screens.Screens.tap
import app.tether.screens.Screens.texts
import app.tether.ui.PairActivity
import app.tether.ui.PhoneActivity
import app.tether.ui.SettingsActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf

/** The phone's own phone app: Recents, Contacts, Keypad and Server (test numbers only). */
@RunWith(ScreenRunner::class)
class PhoneScreenTest {
    private fun s(id: Int, vararg args: Any) = app.getString(id, *args)
    private val telecom get() = shadowOf(app.getSystemService(TelecomManager::class.java))

    @Before fun setUp() {
        Screens.fresh()
    }

    private fun open(intent: Intent.() -> Unit = {}): PhoneActivity = PhoneFixture.open(PhoneActivity::class.java, intent).get()

    private fun twoCalls() = PhoneFixture.providers(listOf(LogRow(1, ADA, CallLog.Calls.MISSED_TYPE, 60_000), LogRow(2, BOB, CallLog.Calls.OUTGOING_TYPE, 120_000)))

    @Test fun opensOnTheKeypadWithFourTabs() {
        val a = open()
        for (t in listOf(R.string.phone_tab_recents, R.string.phone_tab_contacts, R.string.phone_tab_keypad, R.string.phone_tab_server))
            assertTrue(texts(a).toString(), has(a, s(t)))
        assertTrue("the dial pad is shown", has(a, "5") && has(a, s(R.string.dial)))
    }

    @Test fun recentsListTheCallsAndMissedNarrowsThem() {
        twoCalls()
        val a = open()
        tap(a, s(R.string.phone_tab_recents))
        Screens.settle { has(a, ADA) && has(a, BOB) }
        assertTrue(texts(a).toString(), has(a, ADA) && has(a, BOB))
        assertTrue(texts(a).toString(), texts(a).any { it.startsWith(s(R.string.call_type_missed)) })
        tap(a, s(R.string.phone_filter_missed))
        assertTrue(texts(a).toString(), has(a, ADA) && !has(a, BOB))
        tap(a, s(R.string.phone_filter_all))
        assertTrue(texts(a).toString(), has(a, ADA) && has(a, BOB))
    }

    @Test fun searchNarrowsTheRecents() {
        twoCalls()
        val a = open()
        tap(a, s(R.string.phone_tab_recents))
        Screens.settle { has(a, ADA) && has(a, BOB) }
        Screens.all(Screens.root(a)).filterIsInstance<EditText>().single().setText("0002")
        assertTrue(texts(a).toString(), has(a, BOB) && !has(a, ADA))
        Screens.all(Screens.root(a)).filterIsInstance<EditText>().single().setText("zzz")
        assertTrue(texts(a).toString(), has(a, s(R.string.phone_no_results)))
    }

    @Test fun aTapOnARecentCallsBack() {
        PhoneFixture.oneSim()
        twoCalls()
        val a = open()
        tap(a, s(R.string.phone_tab_recents))
        Screens.settle { has(a, BOB) }
        tap(a, BOB)
        assertEquals("tel", telecom.lastOutgoingCall.address.scheme)
        assertEquals(BOB, telecom.lastOutgoingCall.address.schemeSpecificPart)
    }

    @Test fun withTwoSimsACallBackAsksWhichOne() {
        PhoneFixture.twoSims()
        twoCalls()
        val a = open()
        tap(a, s(R.string.phone_tab_recents))
        Screens.settle { has(a, BOB) }
        tap(a, BOB)
        assertTrue("no call before a SIM is chosen", telecom.allOutgoingCalls.isEmpty())
        val list = Screens.alert()!!.listView
        val items = (0 until list.count).map { list.adapter.getItem(it).toString() }
        assertEquals(listOf(s(R.string.dial_on_sim, "Line A"), s(R.string.dial_on_sim, "Line B")), items)
        Screens.tapRow(list, 1)
        @Suppress("DEPRECATION")
        assertEquals("placed on Line B's calling account", PhoneFixture.handle(3),
            telecom.lastOutgoingCall.extras.getParcelable<android.telecom.PhoneAccountHandle>(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE))
    }

    @Test fun theKeypadTypesAndCalls() {
        PhoneFixture.oneSim()
        val a = open()
        Screens.longTap(Screens.require(a, "0"))
        for (d in "10000000002") tap(a, d.toString())
        assertTrue(texts(a).toString(), has(a, "+10000000002"))
        tap(a, s(R.string.dial))
        assertEquals(BOB, telecom.lastOutgoingCall.address.schemeSpecificPart)
        assertFalse("the number is used up", has(a, "+10000000002"))
    }

    @Test fun aTelNumberFillsTheKeypad() {
        val a = open { data = android.net.Uri.parse("tel:$ADA") }
        assertTrue(texts(a).toString(), has(a, ADA))
    }

    @Test fun contactsSaySoWhenThereAreNone() {
        PhoneFixture.providers()
        val a = open()
        tap(a, s(R.string.phone_tab_contacts))
        Screens.settle { has(a, s(R.string.phone_contacts_empty)) }
        assertTrue(texts(a).toString(), has(a, s(R.string.phone_contacts_empty)))
    }

    @Test fun serverShowsTheStatusAndOpensPairingAndSettings() {
        val a = open()
        tap(a, s(R.string.phone_tab_server))
        assertTrue(texts(a).toString(), has(a, s(R.string.state_unpaired)))
        tap(a, s(R.string.phone_server_pairing))
        assertEquals(PairActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className)
        tap(a, s(R.string.ui_settings))
        assertEquals(SettingsActivity::class.java.name, shadowOf(app).nextStartedActivity?.component?.className)
    }
}
