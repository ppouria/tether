package app.tether.ui

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Bundle
import android.provider.CallLog
import android.text.Editable
import android.text.TextWatcher
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.tether.R
import app.tether.core.CallEntry
import app.tether.core.Contact
import app.tether.core.numberKey
import app.tether.link.LinkService

/**
 * The Android phone's own phone app, for when no client is near (and to look after the link): Recents, Contacts, Keypad
 * and Server, laid out as Android's Phone app is, in Tether's look. Recents lists the call log (All / Missed, search,
 * a tap calls back, a long press for more); Contacts lists Favourites and everyone; Keypad is the dial pad with one Call
 * button per SIM and the contacts that match what is typed; Server holds the link's status, pairing, settings and setup.
 * Calls are answered and handled on [CallActivity]; the dial pad's rules (carrier codes, secret codes, voicemail) are
 * [DialActions]'s, shared with [DialerActivity], which stays what Android opens for tel: links and the default phone role.
 */
class PhoneActivity : Screen() {
    private var tab = TAB_KEYPAD
    private var query = ""
    private var missedOnly = false
    private var number = ""

    private var log: List<CallEntry> = emptyList()
    private var logNames: List<String?> = emptyList()
    private var contacts: List<Contact> = emptyList()

    /** Kept across [render] (the link redraws the screen): the search field keeps its focus and text while typing. */
    private val searchField by lazy {
        EditText(this).apply {
            hint = getString(R.string.phone_search); textSize = 14f; setSingleLine()
            setTextColor(col(R.color.text)); setHintTextColor(col(R.color.muted)); background = shape(R.color.surface, 24)
            setPadding(dp(16), dp(12), dp(16), dp(12))
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { query = s?.toString().orEmpty().trim(); fillList() }
            })
        }
    }
    private val listBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private val display by lazy {
        TextView(this).apply {
            textSize = 30f; gravity = Gravity.CENTER; setTextColor(col(R.color.text)); textDirection = View.TEXT_DIRECTION_LTR
            minHeight = dp(48); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.START
        }
    }
    private val suggestBox by lazy { LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tab = savedInstanceState?.getInt("tab") ?: intent.getIntExtra(EXTRA_TAB, TAB_KEYPAD)
        number = savedInstanceState?.getString("number") ?: intent.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart.orEmpty()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab); outState.putString("number", number)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() {
        Thread {
            val calls = runCatching { app.callLog.since(0, MAX_CALLS).reversed() }.getOrDefault(emptyList())
            val names = calls.map { it.name ?: it.num.takeIf { n -> n.isNotEmpty() }?.let(app.contacts::nameFor) }
            val people = runCatching { app.contacts.all(false) }.getOrDefault(emptyList())
            main.post {
                if (isFinishing) return@post
                log = calls; logNames = names; contacts = people
                fillList(); fillSuggestions()
            }
        }.start()
    }

    // ------------------------------------------------------------------ the screen

    /** A view kept across [render] may still sit in the row that held it: take it out before it is added again. */
    private fun <T : View> T.detached(): T = also { (it.parent as? android.view.ViewGroup)?.removeView(it) }

    override fun build() {
        topBar(getString(R.string.app_name), false,
            R.drawable.ic_ui_help to { startActivity(Intent(this, HelpActivity::class.java)) })
        when (tab) {
            TAB_RECENTS -> recentsTab()
            TAB_CONTACTS -> contactsTab()
            TAB_KEYPAD -> keypadTab()
            else -> serverTab()
        }
        tabBar()
    }

    private fun select(t: Int) {
        if (t == tab) return
        tab = t; query = ""; searchField.setText("")
        render()
    }

    private fun tabBar() {
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; background = shape(R.color.surface, 28); setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val items = listOf(
            Triple(TAB_RECENTS, R.drawable.ic_ui_schedule, R.string.phone_tab_recents),
            Triple(TAB_CONTACTS, R.drawable.ic_ui_person, R.string.phone_tab_contacts),
            Triple(TAB_KEYPAD, R.drawable.ic_ui_dialpad, R.string.phone_tab_keypad),
            Triple(TAB_SERVER, R.drawable.ic_ui_settings, R.string.phone_tab_server))
        for ((t, icon, label) in items) {
            val on = t == tab
            val colorId = if (on) R.color.accent else R.color.muted
            // Icon above its label, both centred in the item, which is the same height on every tab; the current tab sits in a tinted pill.
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(4), 0, dp(4), 0)
                if (on) background = shape(R.color.accent, 24, 36)
                isClickable = true; contentDescription = getString(label); tag = t
                setOnClickListener { select(t) }
            }
            item.addView(ImageView(this).apply {
                setImageResource(icon); imageTintList = android.content.res.ColorStateList.valueOf(col(colorId))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { bottomMargin = dp(2) })
            item.addView(text(getString(label), 12f, colorId, medium = on).apply {
                textAlignment = View.TEXT_ALIGNMENT_CENTER; gravity = Gravity.CENTER
                setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; includeFontPadding = false
            }, LinearLayout.LayoutParams(-2, -2))
            bar.addView(item, LinearLayout.LayoutParams(0, dp(60), 1f))
        }
        bottom.addView(bar, LinearLayout.LayoutParams(-1, -2))
    }

    // ------------------------------------------------------------------ recents

    private fun recentsTab() {
        val filter = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        for ((missed, label) in listOf(false to R.string.phone_filter_all, true to R.string.phone_filter_missed)) {
            filter.addView(chip(getString(label)) { missedOnly = missed; render() }.apply {
                alpha = if (missedOnly == missed) 1f else 0.5f
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
        }
        filter.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (log.isNotEmpty()) filter.addView(link(getString(R.string.phone_delete_all)) { confirmDeleteAll() })
        content.addView(searchField.detached(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        content.addView(filter, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        permissionsBanner(Manifest.permission.READ_CALL_LOG, log.isEmpty())
        content.addView(listBox.detached(), LinearLayout.LayoutParams(-1, -2))
        fillList()
    }

    private fun callRows() {
        val q = query.lowercase()
        val qDigits = numberKey(query)
        val shown = log.withIndex().filter { (i, e) ->
            (!missedOnly || e.type == CallLog.Calls.MISSED_TYPE) && (q.isEmpty() ||
                (logNames[i] ?: "").lowercase().contains(q) || (qDigits.isNotEmpty() && numberKey(e.num).contains(qDigits)) || e.num.contains(q))
        }
        if (shown.isEmpty()) { listBox.addView(muted(getString(if (log.isEmpty() && query.isEmpty()) R.string.dialer_recents_empty else R.string.phone_no_results), 14f)); return }
        val card = card(listBox)
        for ((i, e) in shown) {
            val bad = e.type == CallLog.Calls.MISSED_TYPE || e.type == CallLog.Calls.REJECTED_TYPE || e.type == CallLog.Calls.BLOCKED_TYPE
            val arrow = when { bad -> "\u2198"; e.type == CallLog.Calls.OUTGOING_TYPE -> "\u2197"; else -> "\u2199" }
            val kind = getString(when (e.type) {
                CallLog.Calls.MISSED_TYPE -> R.string.call_type_missed
                CallLog.Calls.OUTGOING_TYPE -> R.string.call_type_out
                CallLog.Calls.REJECTED_TYPE -> R.string.call_type_rejected
                CallLog.Calls.BLOCKED_TYPE -> R.string.call_type_blocked
                else -> R.string.call_type_in
            })
            val sim = e.sub?.let { simNames[it] }
            val name = logNames[i] ?: e.num.ifEmpty { getString(R.string.unknown_caller) }
            val sub = listOfNotNull("$arrow $kind", sim, e.dur.takeIf { it > 0 }?.let { DateUtils.formatElapsedTime(it.toLong()) }).joinToString(" · ")
            val r = listRow(card, avatar(logNames[i], bad), name, sub, if (bad) R.color.bad else R.color.text,
                trail = DateUtils.getRelativeTimeSpanString(e.date, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS, DateUtils.FORMAT_ABBREV_RELATIVE).toString(),
                onClick = if (e.num.isEmpty()) null else ({ call(e.num, e.sub) }))
            if (e.num.isNotEmpty()) r.setOnLongClickListener { callMenu(e, logNames[i]); true }
        }
    }

    private fun callMenu(e: CallEntry, name: String?) {
        val items = listOf(
            getString(R.string.phone_call_back) to { call(e.num, e.sub) },
            getString(R.string.phone_edit_number) to { number = e.num; select(TAB_KEYPAD) },
            getString(R.string.phone_copy_number) to { copy(e.num) },
            getString(R.string.phone_delete_call) to { deleteCalls(listOf(e.id)) })
        AlertDialog.Builder(this).setTitle(name ?: e.num)
            .setItems(items.map { it.first }.toTypedArray()) { _, i -> items[i].second() }.show()
    }

    private fun confirmDeleteAll() {
        AlertDialog.Builder(this).setMessage(R.string.phone_delete_all_confirm)
            .setPositiveButton(R.string.phone_delete_all) { _, _ -> deleteCalls(null) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun deleteCalls(ids: List<Long>?) {
        Thread {
            app.callLog.delete(ids)
            main.post { if (!isFinishing) load() }
        }.start()
    }

    // ------------------------------------------------------------------ contacts

    private fun contactsTab() {
        content.addView(searchField.detached(), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        permissionsBanner(Manifest.permission.READ_CONTACTS, contacts.isEmpty())
        content.addView(listBox.detached(), LinearLayout.LayoutParams(-1, -2))
        fillList()
    }

    private fun contactRows() {
        val q = query.lowercase()
        val qDigits = numberKey(query)
        val found = contacts.filter { c ->
            q.isEmpty() || c.name.lowercase().contains(q) || (qDigits.isNotEmpty() && c.phones.any { numberKey(it.n).contains(qDigits) })
        }
        if (found.isEmpty()) { listBox.addView(muted(getString(if (contacts.isEmpty() && query.isEmpty()) R.string.phone_contacts_empty else R.string.phone_no_results), 14f)); return }
        val favourites = found.filter { it.starred }
        if (favourites.isNotEmpty()) {
            listBox.addView(muted(getString(R.string.phone_favourites)).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) })
            contactCard(favourites)
        }
        val rest = found.filter { !it.starred }
        if (rest.isNotEmpty()) {
            if (favourites.isNotEmpty()) listBox.addView(muted(getString(R.string.phone_all_contacts)).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) })
            contactCard(rest.take(MAX_ROWS))
            if (rest.size > MAX_ROWS) listBox.addView(muted(getString(R.string.phone_search_more)).apply { setPadding(dp(4), 0, dp(4), dp(12)) })
        }
    }

    private fun contactCard(list: List<Contact>) {
        val card = card(listBox)
        for (c in list) {
            val title = c.name.ifEmpty { c.phones.firstOrNull()?.n.orEmpty() }
            val r = listRow(card, avatar(c.name.ifEmpty { null }, false), title, c.phones.firstOrNull()?.n,
                trail = if (c.starred) "\u2605" else null, onClick = { contactSheet(c) })
            r.setOnLongClickListener { toggleStar(c); true }
        }
    }

    private fun contactSheet(c: Contact) {
        if (c.phones.size == 1) { call(c.phones[0].n, null); return }
        val items = c.phones.map { "${it.n}  ·  ${it.label?.takeIf { l -> l.isNotEmpty() } ?: it.type}" }
        AlertDialog.Builder(this).setTitle(c.name).setItems(items.toTypedArray()) { _, i -> call(c.phones[i].n, null) }
            .setNeutralButton(if (c.starred) R.string.phone_remove_favourite else R.string.phone_add_favourite) { _, _ -> toggleStar(c) }
            .show()
    }

    private fun toggleStar(c: Contact) {
        Thread {
            app.contacts.setStarred(c.id, !c.starred)
            main.post { if (!isFinishing) load() }
        }.start()
    }

    // ------------------------------------------------------------------ keypad

    private fun keypadTab() {
        // The pad fills what is left of the screen: suggestions, number and Call keep their places while contacts load
        // and while a number is typed; the keys share the height that remains.
        val pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; minimumHeight = dp(460) }
        content.addView(pad, LinearLayout.LayoutParams(-1, 0, 1f))
        pad.addView(suggestBox.detached(), LinearLayout.LayoutParams(-1, dp(56)))
        val field = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        field.addView(View(this), LinearLayout.LayoutParams(dp(48), dp(48)))
        field.addView(display.detached(), LinearLayout.LayoutParams(0, -2, 1f))
        field.addView(TextView(this).apply {
            text = "\u232B"; textSize = 24f; gravity = Gravity.CENTER; setTextColor(col(R.color.muted))
            contentDescription = getString(R.string.dial_delete); isClickable = true; isLongClickable = true
            setOnClickListener { erase() }; setOnLongClickListener { number = ""; refreshNumber(); true }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        pad.addView(field, LinearLayout.LayoutParams(-1, dp(56)))
        val letters = mapOf('2' to "ABC", '3' to "DEF", '4' to "GHI", '5' to "JKL", '6' to "MNO", '7' to "PQRS", '8' to "TUV", '9' to "WXYZ", '0' to "+")
        for (line in listOf("123", "456", "789", "*0#")) {
            val rowView = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (d in line) {
                val cell = LinearLayout(this).apply { gravity = Gravity.CENTER }
                cell.addView(key(d.toString(), letters[d]).apply {
                    setOnClickListener { type(d.toString()) }
                    when (d) {
                        '0' -> setOnLongClickListener { type("+"); true }
                        '1' -> setOnLongClickListener { DialActions.voicemail(this@PhoneActivity); true }
                    }
                }, LinearLayout.LayoutParams(dp(76), dp(76)))
                rowView.addView(cell, LinearLayout.LayoutParams(0, -1, 1f))
            }
            pad.addView(rowView, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        val calls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        // One Call button per SIM on a dual-SIM phone (never Android's "ask every time"), one plain button otherwise.
        if (sims.size > 1) for (s in sims) calls.addView(callButton(getString(R.string.dial_on_sim, s.optString("name"))) { place(s.optInt("sub")) },
            LinearLayout.LayoutParams(0, dp(64), 1f).apply { setMargins(dp(4), 0, dp(4), 0) })
        else calls.addView(callButton(getString(R.string.dial)) { place(sims.firstOrNull()?.optInt("sub")) }, LinearLayout.LayoutParams(0, dp(64), 1f))
        pad.addView(calls, LinearLayout.LayoutParams(-1, dp(64)).apply { topMargin = dp(8); bottomMargin = dp(4) })
        refreshNumber()
    }

    private fun type(s: String) { number += s; refreshNumber() }
    private fun erase() { if (number.isNotEmpty()) { number = number.dropLast(1); refreshNumber() } }

    private fun refreshNumber() {
        // Empty: the hint, small; typed: the number, large. The row keeps its height either way.
        display.text = number.ifEmpty { getString(R.string.dialer_hint) }
        display.textSize = if (number.isEmpty()) 16f else 30f
        display.setTextColor(col(if (number.isEmpty()) R.color.muted else R.color.text))
        display.contentDescription = number.ifEmpty { getString(R.string.dialer_hint) }
        fillSuggestions()
    }

    private fun place(sub: Int?) {
        if (DialActions.place(this, number, sub)) { number = ""; refreshNumber() }
    }

    /** Up to two contacts whose number contains the digits typed, side by side in a strip of fixed height (a dial pad, not a name search). */
    private fun fillSuggestions() {
        suggestBox.removeAllViews()
        val digits = number.filter { it.isDigit() }
        if (tab != TAB_KEYPAD || digits.length < 2) return
        fun matches(p: app.tether.core.Phone) = numberKey(p.n).contains(digits) || p.n.filter { it.isDigit() }.contains(digits)
        val hits = contacts.filter { c -> c.phones.any(::matches) }.take(2)
        hits.forEachIndexed { i, c ->
            val p = c.phones.first(::matches)
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; background = shape(R.color.surface, 16)
                setPadding(dp(12), 0, dp(12), 0); isClickable = true; contentDescription = "${c.name} ${p.n}"
                setOnClickListener { number = p.n; refreshNumber() }
            }
            chip.addView(text(c.name, 14f, medium = true).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END })
            chip.addView(muted(p.n).apply { setSingleLine(); textDirection = View.TEXT_DIRECTION_LTR })
            suggestBox.addView(chip, LinearLayout.LayoutParams(0, -1, 1f).apply { setMargins(if (i > 0) dp(8) else 0, dp(4), 0, dp(4)) })
        }
    }

    // ------------------------------------------------------------------ server

    private fun serverTab() {
        val svc = LinkService.running
        if (svc?.peripheral?.enabled == false) banner(R.drawable.ic_ui_bluetooth_disabled, getString(R.string.ui_bt_off_title),
            getString(R.string.ui_bt_off_body), getString(R.string.ui_open_settings)) {
            runCatching { startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) }
        }
        showProblems()
        val conn = app.hub.conn
        val linked = conn?.isUp == true
        val ready = linked && helperRunning()
        val status = card()
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        top.addView(iconCircle(when { ready -> R.drawable.ic_ui_check_circle; linked -> R.drawable.ic_ui_link; else -> R.drawable.ic_ui_smartphone },
            if (linked) Tone.OK else if (app.keys.isPaired) Tone.NEUTRAL else Tone.WARN, 48).apply {
            (layoutParams as LinearLayout.LayoutParams).marginEnd = dp(12)
        })
        val names = app.keys.centrals().filter { c -> app.hub.targets().any { it.peerKey.contentEquals(c.key) } }.joinToString { it.name }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(getString(when {
            ready -> R.string.ui_ready
            linked -> R.string.ui_linked
            app.keys.isPaired -> R.string.ui_waiting
            else -> R.string.state_unpaired
        }), 16f, medium = true))
        texts.addView(muted(when {
            linked -> getString(R.string.ui_linked_sub, names.ifEmpty { "–" }, conn!!.transport.label)
            app.keys.isPaired -> getString(R.string.ui_waiting_sub)
            else -> getString(R.string.ui_unpaired_sub)
        }))
        top.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        status.addView(top)

        val server = card()
        row(server, R.drawable.ic_ui_qr_code_2, Tone.ACCENT, getString(R.string.phone_server_pairing), getString(R.string.phone_server_pairing_sub),
            end = chevron()) { startActivity(Intent(this, PairActivity::class.java)) }
        row(server, R.drawable.ic_ui_devices, Tone.NEUTRAL, getString(R.string.ui_paired_devices),
            java.text.NumberFormat.getIntegerInstance().format(app.keys.centrals().size), end = chevron()) {
            startActivity(Intent(this, PairActivity::class.java))
        }
        row(server, R.drawable.ic_ui_settings, Tone.NEUTRAL, getString(R.string.ui_settings), getString(R.string.phone_server_settings_sub),
            end = chevron()) { startActivity(Intent(this, SettingsActivity::class.java)) }
        row(server, R.drawable.ic_ui_verified_user, Tone.NEUTRAL, getString(R.string.phone_server_setup), getString(R.string.phone_server_setup_sub),
            end = chevron()) { startActivity(Intent(this, MainActivity::class.java)) }

        val more = card()
        row(more, R.drawable.ic_ui_graphic_eq, Tone.NEUTRAL, getString(R.string.ui_call_audio), when {
            app.hub.helper.audioLevel() == "unavailable" -> getString(R.string.ui_audio_none)
            helperRunning() -> getString(R.string.ui_audio_working)
            else -> getString(R.string.ui_audio_stopped)
        }, end = chevron()) { startActivity(Intent(this, HelpActivity::class.java)) }
        row(more, R.drawable.ic_ui_list_alt, Tone.NEUTRAL, getString(R.string.link_log), getString(R.string.ui_link_log_sub),
            end = chevron()) { showLinkLog() }
        row(more, R.drawable.ic_ui_help, Tone.NEUTRAL, getString(R.string.ui_help), end = chevron()) {
            startActivity(Intent(this, HelpActivity::class.java))
        }
    }

    // ------------------------------------------------------------------ calling

    private val sims get() = runCatching { app.sims.sims() }.getOrDefault(emptyList())
    private val simNames: Map<Int, String> get() =
        sims.takeIf { it.size > 1 }?.associate { it.optInt("sub") to it.optString("name") } ?: emptyMap()

    /** Calls [n]: on [preferred] (the SIM a recent call used) while the phone still has it, else the SIM asked for. */
    private fun call(n: String, preferred: Int?) {
        val list = sims
        val sub = preferred?.takeIf { p -> list.size > 1 && list.any { it.optInt("sub") == p } }
        if (sub != null || list.size <= 1) { DialActions.place(this, n, sub ?: list.firstOrNull()?.optInt("sub")); return }
        AlertDialog.Builder(this).setTitle(n).setMessage(R.string.phone_choose_sim)
            .setItems(list.map { getString(R.string.dial_on_sim, it.optString("name")) }.toTypedArray()) { _, i ->
                DialActions.place(this, n, list[i].optInt("sub"))
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun copy(n: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(null, n))
        Toast.makeText(this, R.string.phone_copied, Toast.LENGTH_SHORT).show()
    }

    // ------------------------------------------------------------------ pieces

    private fun fillList() {
        listBox.removeAllViews()
        when (tab) { TAB_RECENTS -> callRows(); TAB_CONTACTS -> contactRows() }
    }

    private fun permissionsBanner(permission: String, empty: Boolean) {
        if (!empty || checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return
        banner(R.drawable.ic_ui_warning, getString(R.string.phone_need_permissions), null, getString(R.string.ui_allow)) {
            startActivity(Intent(this, MainActivity::class.java))
        }
    }

    /** A dial pad key: the digit, and under it the letters it stands for. */
    private fun key(t: String, letters: String?) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; isClickable = true
        background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(col(R.color.surface)) }
        contentDescription = t
        addView(text(t, 26f).apply { textAlignment = View.TEXT_ALIGNMENT_CENTER; includeFontPadding = false })
        addView(muted(letters ?: " ").apply {
            textAlignment = View.TEXT_ALIGNMENT_CENTER; includeFontPadding = false; textSize = 10f; letterSpacing = 0.1f
        })
    }

    private fun callButton(t: String, onClick: () -> Unit) = TextView(this).apply {
        text = t; textSize = 16f; gravity = Gravity.CENTER; setTextColor(col(R.color.text)); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = shape(R.color.ok, 32); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
        val icon = getDrawable(R.drawable.ic_ui_call)!!.mutate().apply { setTint(col(R.color.text)); setBounds(0, 0, dp(22), dp(22)) }
        setCompoundDrawablesRelative(icon, null, null, null); compoundDrawablePadding = dp(8)
        setPadding(dp(16), 0, dp(16), 0)
        isClickable = true; setOnClickListener { onClick() }
    }

    /** A round avatar: the first letter of the name (a person for a number without one; red for a call not answered). */
    private fun avatar(name: String?, bad: Boolean): View {
        val colorId = if (bad) R.color.bad else R.color.accent
        val bg = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL; setColor(col(colorId)); alpha = 36 }
        val letter = name?.trim()?.firstOrNull()?.takeIf { it.isLetterOrDigit() }?.uppercaseChar()?.toString()
        return if (letter != null) TextView(this).apply {
            text = letter; textSize = 16f; gravity = Gravity.CENTER; setTextColor(col(colorId)); background = bg
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        } else ImageView(this).apply {
            setImageResource(R.drawable.ic_ui_person); imageTintList = android.content.res.ColorStateList.valueOf(col(colorId))
            background = bg; setPadding(dp(8), dp(8), dp(8), dp(8)); importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    /** One line of a list card: [lead] (40 dp), title with a line under it, and a small value at the end; hairline between lines. */
    private fun listRow(card: LinearLayout, lead: View, title: CharSequence, sub: CharSequence?, titleColor: Int = R.color.text,
                        trail: CharSequence? = null, onClick: (() -> Unit)?): LinearLayout {
        if (card.childCount > 0) card.addView(View(this).apply { background = shape(R.color.muted, 0, 48) }, LinearLayout.LayoutParams(-1, 1).apply { marginStart = dp(52) })
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(64); setPadding(0, dp(8), 0, dp(8))
            if (onClick != null) {
                val tv = android.util.TypedValue()
                if (theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)) background = getDrawable(tv.resourceId)
                isClickable = true; setOnClickListener { onClick() }
            }
        }
        r.addView(lead, LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) })
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(title, 16f, titleColor).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END })
        if (sub != null) texts.addView(muted(sub, 12f).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END })
        r.addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
        if (trail != null) r.addView(muted(trail, 12f).apply { setSingleLine() }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) })
        card.addView(r, LinearLayout.LayoutParams(-1, -2))
        return r
    }

    companion object {
        const val TAB_RECENTS = 0
        const val TAB_CONTACTS = 1
        const val TAB_KEYPAD = 2
        const val TAB_SERVER = 3
        const val EXTRA_TAB = "tab"
        private const val MAX_CALLS = 300
        private const val MAX_ROWS = 400
    }
}
