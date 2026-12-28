package app.tether.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.CallLog
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import app.tether.R
import app.tether.TetherApp
import app.tether.core.CallEntry
import app.tether.core.Contact
import app.tether.core.ContactSearch
import app.tether.core.KeypadMatch
import app.tether.data.Ussd
import app.tether.data.UssdCode
import app.tether.telecom.CallRegistry
import app.tether.telecom.CallScreen
import org.json.JSONObject

/**
 * The Android phone's own dial pad and recent calls (ACTION_DIAL, tel: links, the call log view, the missed-call
 * notification), for when no client is near: a key pad, one Call button per SIM, carrier codes with their answer shown
 * here, dialer secret codes, voicemail on a long press of 1. Until 1.3.0 it was a bare number field.
 */
class DialerActivity : Activity() {
    private lateinit var app: TetherApp
    private lateinit var number: EditText
    private lateinit var recents: LinearLayout
    private var contacts = emptyList<Contact>()
    private var index = KeypadMatch.Index(emptyList())
    private lateinit var matches: LinearLayout
    private var recentRows = emptyList<CallEntry>()
    private var recentNames = emptyList<String?>()
    private var generation = 0
    private val main = Handler(Looper.getMainLooper())

    private var searching = false
    private lateinit var header: LinearLayout
    private lateinit var filterBar: View
    private var backCallback: Any? = null
    private lateinit var pad: LinearLayout
    private lateinit var openPad: View
    private lateinit var history: ScrollView
    private var filter = 0
    private var searchTerm = ""
    private lateinit var filters: LinearLayout
    private val compact get() = resources.configuration.screenHeightDp < 690

    private fun shape(color: Int, radius: Int = 24) = GradientDrawable().apply {
        setColor(getColor(color)); cornerRadius = dp(radius).toFloat()
    }

    private fun action(icon: Int, title: Int, click: () -> Unit) = android.widget.ImageButton(this).apply {
        contentDescription = getString(title)
        setImageResource(icon); setColorFilter(getColor(R.color.accent))
        background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(getColor(R.color.muted)),
            null, shape(R.color.text))
        layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
        setOnClickListener { click() }
    }

    private fun showPad(show: Boolean) {
        if (show && searching) closeSearch()
        (pad.parent as? ScrollView)?.visibility = if (show) View.VISIBLE else View.GONE
        pad.visibility = if (show) View.VISIBLE else View.GONE
        openPad.visibility = if (show) View.GONE else View.VISIBLE
        history.setPadding(0, 0, 0, if (show) 0 else dp(86))
        header.visibility = if (show) View.GONE else View.VISIBLE
        filterBar.visibility = header.visibility
        watchBack(show || searching)
        showMatches()
    }

    private fun watchBack(show: Boolean) {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (show && backCallback == null) {
                val callback = android.window.OnBackInvokedCallback { if (searching) closeSearch() else showPad(false) }
                onBackInvokedDispatcher.registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
                backCallback = callback
            } else if (!show) (backCallback as? android.window.OnBackInvokedCallback)?.let {
                onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it)
                backCallback = null
            }
        }
    }

    @Deprecated("For Android 12 and earlier")
    override fun onBackPressed() {
        if (searching) closeSearch() else if (pad.visibility == View.VISIBLE) showPad(false) else super.onBackPressed()
    }

    private fun filterChips() {
        filters.removeAllViews()
        for ((type, title) in listOf(0 to R.string.dialer_all, 3 to R.string.dialer_missed,
            1 to R.string.call_type_in, 2 to R.string.call_type_out, 6 to R.string.call_type_blocked)) {
            val active = type == filter
            filters.addView(text(getString(title), if (active) R.color.background else R.color.text, 14f).apply {
                setPadding(dp(16), 0, dp(16), 0); gravity = Gravity.CENTER; isSelected = active
                background = shape(if (active) R.color.accent else R.color.surface)
                setOnClickListener {
                    filter = type; filterChips(); showRecents(recentRows, recentNames); history.scrollTo(0, 0)
                }
            }, LinearLayout.LayoutParams(-2, dp(38)).apply { marginEnd = dp(8) })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = application as TetherApp
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(32), dp(14), dp(24))
            setBackgroundColor(getColor(R.color.background))
        }
        header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(text(getString(R.string.dialer_recents), R.color.text, 25f).apply {
            setTypeface(typeface, Typeface.BOLD); setPadding(dp(6),0,0,0)
        }, LinearLayout.LayoutParams(0,-2,1f))
        header.addView(action(android.R.drawable.ic_menu_search, R.string.dialer_search_calls) { searchCalls() })
        header.addView(action(android.R.drawable.btn_star_big_on, R.string.dialer_favorites) { directory(true) })
        header.addView(action(android.R.drawable.ic_menu_myplaces, R.string.dialer_contacts) { directory(false) })
        root.addView(header)
        filters = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        filterChips()
        filterBar = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false; addView(filters, android.widget.FrameLayout.LayoutParams(-2, -1))
        }
        root.addView(filterBar, LinearLayout.LayoutParams(-1, dp(52)))
        recents = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        history = ScrollView(this).apply { addView(recents); clipToPadding = false }
        matches = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        openPad = action(R.drawable.ic_ui_dialpad, R.string.call_keypad) { showPad(true) }.apply {
            background = shape(R.color.accent, 20); setColorFilter(getColor(R.color.background)); elevation = dp(6).toFloat()
        }
        root.addView(android.widget.FrameLayout(this).apply {
            addView(history)
            addView(ScrollView(context).apply { addView(matches); tag = "results"; visibility = View.GONE })
            addView(openPad, android.widget.FrameLayout.LayoutParams(dp(64),dp(64),Gravity.BOTTOM or Gravity.END).apply {
                marginEnd = dp(8); bottomMargin = dp(10)
            })
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        pad = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        val handle = android.widget.FrameLayout(this).apply {
            addView(View(context).apply { background = shape(R.color.muted) },
                android.widget.FrameLayout.LayoutParams(dp(38),dp(4),Gravity.CENTER))
            contentDescription = getString(R.string.call_keypad_hide)
            setOnClickListener { showPad(false) }
            var startY = 0f
            setOnTouchListener { view, event ->
                when (event.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> startY = event.rawY
                    android.view.MotionEvent.ACTION_MOVE -> pad.translationY = (event.rawY - startY).coerceAtLeast(0f)
                    android.view.MotionEvent.ACTION_CANCEL -> pad.translationY = 0f
                    android.view.MotionEvent.ACTION_UP -> {
                        pad.translationY = 0f
                        if (event.rawY - startY >= dp(32) || kotlin.math.abs(event.rawY - startY) < dp(6)) view.performClick()
                    }
                }
                true
            }
        }
        pad.addView(handle, LinearLayout.LayoutParams(-1, dp(28)))
        number = EditText(this).apply {
            hint = getString(R.string.dialer_hint); textSize = 30f; gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setTextColor(getColor(R.color.text))
            setHintTextColor(getColor(R.color.muted)); inputType = android.text.InputType.TYPE_CLASS_PHONE
            textDirection = View.TEXT_DIRECTION_LTR; showSoftInputOnFocus = false; background = null
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val field = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        number.setSingleLine()

        field.addView(action(android.R.drawable.ic_menu_edit, R.string.dialer_add) {
            if (number.text.isNotBlank()) addNumber(number.text.toString())
        })
        field.addView(number)
        field.addView(action(android.R.drawable.ic_input_delete, R.string.dial_delete) { erase() }.apply {
            setOnLongClickListener { number.setText(""); true }
        })
        pad.addView(field, LinearLayout.LayoutParams(-1, dp(54)))
        number.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = showMatches()
        })
        val letters = listOf("", "", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ")
        for (line in listOf("123", "456", "789", "*0#")) {
            val row = LinearLayout(this).apply { layoutDirection = View.LAYOUT_DIRECTION_LTR; gravity = Gravity.CENTER }
            for (d in line) {
                val sub = if (d == '0') "+" else letters.getOrNull(d - '0').orEmpty()
                val key = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
                    background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(getColor(R.color.accent)),
                        shape(R.color.surface, 36), null)
                    addView(text(d.toString(), R.color.text, if (compact) 24f else 29f).apply {
                        textAlignment = View.TEXT_ALIGNMENT_CENTER; gravity = Gravity.CENTER; includeFontPadding = false
                    })
                    addView(text(sub.ifEmpty { " " }, R.color.muted, 10f).apply {
                        if (sub.isEmpty()) visibility = View.INVISIBLE
                        textAlignment = View.TEXT_ALIGNMENT_CENTER; gravity = Gravity.CENTER; includeFontPadding = false
                        letterSpacing = 0.13f
                    })
                    isFocusable = true
                    setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); type(d.toString()) }
                    when (d) {
                        '0' -> setOnLongClickListener { type("+"); true }
                        '1' -> setOnLongClickListener { voicemail(); true }
                    }
                }
                row.addView(key, LinearLayout.LayoutParams(0, dp(if (compact) 54 else 64), 1f).apply { setMargins(dp(4),dp(3),dp(4),dp(3)) })
            }
            pad.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        val calls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(8)) }
        val sims = runCatching { app.sims.sims() }.getOrDefault(emptyList())
        // One Call button per SIM on a dual-SIM phone (never Android's "ask every time"), one plain button otherwise.
        if (sims.size > 1) for (s in sims) calls.addView(callButton(getString(R.string.dial_on_sim, s.optString("name"))) { place(s.optInt("sub")) })
        else calls.addView(callButton(getString(R.string.dial)) { place(sims.firstOrNull()?.optInt("sub")) })
        pad.addView(calls, LinearLayout.LayoutParams(-1,-2))
        val landscape = resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
        if (landscape || resources.configuration.screenHeightDp < 560) {
            root.addView(ScrollView(this).apply { addView(pad) }, LinearLayout.LayoutParams(-1,0,2f))
        } else root.addView(pad)
        root.setOnApplyWindowInsetsListener { view, insets ->
            val (top, bottom) = if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                bars.top to bars.bottom
            } else @Suppress("DEPRECATION") (insets.systemWindowInsetTop to insets.systemWindowInsetBottom)
            view.setPadding(dp(14), top + dp(4), dp(14), bottom)
            insets
        }
        setContentView(root)
        showPad(savedInstanceState?.getBoolean("pad") ?: (intent.action == android.content.Intent.ACTION_DIAL))
        savedInstanceState?.getString("digits")?.let { number.setText(it); number.setSelection(it.length) }
        if (savedInstanceState == null) fill(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("digits", number.text.toString())
        outState.putBoolean("pad", pad.visibility == View.VISIBLE)
        super.onSaveInstanceState(outState)
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        showPad(intent.action == android.content.Intent.ACTION_DIAL)
        fill(intent)
    }

    private fun fill(i: android.content.Intent?) {
        val n = i?.data?.takeIf { it.scheme == "tel" }?.schemeSpecificPart ?: return
        showPad(true); number.setText(n); number.setSelection(number.text.length)
    }

    @SuppressLint("MissingPermission")   // MODIFY_PHONE_STATE or the default phone app: Tether is the latter
    override fun onResume() {
        super.onResume()
        loadRecents()
        // Seen here: Android marks the missed calls read and takes their notification back (MissedCalls).
        runCatching { getSystemService(TelecomManager::class.java).cancelMissedCallsNotification() }
    }

    private fun type(s: String) {
        val start = number.selectionStart.takeIf { it >= 0 } ?: number.text.length
        val end = number.selectionEnd.takeIf { it >= 0 } ?: start
        number.text.replace(minOf(start, end), maxOf(start, end), s)
    }

    private fun erase() {
        val at = number.selectionStart.let { if (it < 0) number.text.length else it }
        val end = number.selectionEnd.takeIf { it >= 0 } ?: at
        if (at != end) number.text.delete(minOf(at, end), maxOf(at, end))
        else if (at > 0) number.text.delete(at - 1, at)
    }

    private fun place(sub: Int?) {
        val n = number.text.toString().trim()
        if (n.isEmpty()) return
        // *#*#…#*#*: the code goes to the app that registered it, as the phone's own dialer would send it.
        CallScreen.secretCode(n)?.let { code ->
            runCatching { getSystemService(TelephonyManager::class.java).sendDialerSpecialCode(code) }
                .onFailure { Toast.makeText(this, getString(R.string.dial_failed, it.javaClass.simpleName), Toast.LENGTH_LONG).show() }
            number.setText(""); return
        }
        // A carrier code (*123#): sent as a USSD request so its answer shows here, whatever this phone's telephony does
        // with codes dialed as calls.
        if (UssdCode.valid(n)) { ussd(n, sub); return }
        val err = CallRegistry.dial(this, n, sub)
        if (err != null) Toast.makeText(this, getString(R.string.dial_failed, err), Toast.LENGTH_LONG).show() else number.setText("")
    }

    private fun ussd(code: String, sub: Int?) {
        val dialog = AlertDialog.Builder(this).setTitle(code).setMessage(R.string.ussd_waiting)
            .setPositiveButton(android.R.string.ok, null).show()
        Thread {
            val r: JSONObject = Ussd(this).send(code, sub)
            main.post {
                if (isFinishing) return@post
                dialog.setMessage(if (r.optBoolean("ok")) r.optString("text") else getString(R.string.ussd_failed) + "\n" + r.optString("err"))
            }
        }.start()
        number.setText("")
    }

    @SuppressLint("MissingPermission")
    private fun voicemail() {
        val extras = Bundle()
        app.sims.accountFor(null)?.let { extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, it) }
        runCatching { getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("voicemail", "", null), extras) }
            .onFailure { Toast.makeText(this, getString(R.string.dial_failed, it.message ?: it.javaClass.simpleName), Toast.LENGTH_LONG).show() }
    }

    private fun fillNumber(value: String) {
        number.setText(value)
        number.setSelection(number.text.length)
        showPad(true)
    }

    private fun closeSearch() {
        if (!searching) return
        searching = false
        getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(header.windowToken, 0)
        header.removeViews(4, header.childCount - 4)
        for (i in 0..3) header.getChildAt(i).visibility = View.VISIBLE
        searchTerm = ""
        showRecents(recentRows, recentNames)
        watchBack(false)
    }

    private fun searchCalls() {
        if (searching) return
        searching = true
        watchBack(true)
        for (i in 0..3) header.getChildAt(i).visibility = View.GONE
        header.addView(action(R.drawable.ic_ui_arrow_back, android.R.string.cancel) { closeSearch() })
        val query = EditText(this).apply {
            setHint(R.string.dialer_search_calls); setSingleLine()
            textSize = 16f; background = shape(R.color.surface); setPadding(dp(16),0,dp(12),0)
            setTextColor(getColor(R.color.text)); setHintTextColor(getColor(R.color.muted))
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    searchTerm = s.toString().trim(); showRecents(recentRows, recentNames); history.scrollTo(0,0)
                }
            })
        }
        header.addView(query, LinearLayout.LayoutParams(0,dp(48),1f))
        header.addView(action(android.R.drawable.ic_input_delete, R.string.dial_delete) { query.setText("") })
        query.requestFocus()
        query.post { if (searching) getSystemService(android.view.inputmethod.InputMethodManager::class.java).showSoftInput(query, 0) }
    }

    private fun showMatches() {
        matches.removeAllViews()
        val query = number.text.toString()
        number.textSize = when { query.length > 16 -> 17f; query.length > 11 -> 22f; else -> 30f }
        val field = number.parent as LinearLayout
        field.getChildAt(0).visibility = if (query.isBlank() || query.any { it == '*' || it == '#' }) View.INVISIBLE else View.VISIBLE
        field.getChildAt(2).visibility = if (query.isBlank()) View.INVISIBLE else View.VISIBLE
        val results = matches.parent as ScrollView
        results.visibility = View.GONE
        history.visibility = View.VISIBLE
        if (pad.visibility != View.VISIBLE) return
        results.visibility = View.VISIBLE
        results.scrollTo(0,0)
        history.visibility = View.GONE
        val title = R.string.call_keypad
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        bar.addView(action(R.drawable.ic_ui_arrow_back, R.string.call_keypad_hide) { showPad(false) })
        bar.addView(text(getString(title), R.color.text, 22f).apply { setTypeface(typeface, Typeface.BOLD) },
            LinearLayout.LayoutParams(0,-2,1f))
        bar.addView(action(android.R.drawable.ic_menu_myplaces, R.string.dialer_contacts) { directory(false) })
        matches.addView(bar)
        if (query.any { it == '*' || it == '#' }) return
        val choices = if (query.isEmpty()) {
            contacts.filter { it.starred }.flatMap { person -> person.phones.take(1).map { person.name to it.n } }
                .ifEmpty { recentRows.mapIndexedNotNull { i, call ->
                    recentNames[i]?.let { it to call.num }
                }.distinctBy { it.second } }.take(8)
        } else index.suggestions(query).take(16).map { it.name to it.number }
        if (choices.isEmpty() && query.isNotEmpty()) {
            matches.addView(text(getString(R.string.dialer_add), R.color.accent, 16f).apply {
                setPadding(dp(18),dp(16),dp(18),dp(16))
                setOnClickListener { addNumber(query) }
            })
        }
        for ((name, value) in choices) {
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(6), dp(12), dp(6))
                setOnClickListener { fillNumber(value) }
                background = shape(R.color.surface, 18)
            }
            row.addView(text(name.take(1).uppercase(), R.color.accent, 16f).apply {
                gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; background = shape(R.color.background)
            }, LinearLayout.LayoutParams(dp(40),dp(40)).apply { marginEnd = dp(12) })
            val lines = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            lines.addView(text(name, R.color.text, 16f).apply { setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END })
            lines.addView(text(value, R.color.muted, 14f).apply { textDirection = View.TEXT_DIRECTION_LTR })
            row.addView(lines, LinearLayout.LayoutParams(0,-2,1f))
            matches.addView(row, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(4) })
        }
    }

    private fun addNumber(value: String) {
        val insert = android.content.Intent(android.content.Intent.ACTION_INSERT, android.provider.ContactsContract.Contacts.CONTENT_URI)
            .putExtra(android.provider.ContactsContract.Intents.Insert.PHONE, value)
        runCatching { startActivity(insert) }.onFailure { Toast.makeText(this,it.javaClass.simpleName,Toast.LENGTH_SHORT).show() }
    }

    private fun directory(favorites: Boolean) {
        val people = contacts.filter { !favorites || it.starred }.flatMap { c ->
            c.phones.filter { it.n.isNotBlank() }.map { c.name to it.n }
        }
        val adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_list_item_1, mutableListOf<String>())
        val search = EditText(this).apply { setHint(R.string.dialer_search); setSingleLine() }
        var shown = people
        fun filter() {
            shown = people.filter { ContactSearch.matches(search.text.toString(), listOf(it.first), listOf(it.second)) }
            adapter.clear()
            adapter.addAll(shown.map { it.first + "  ·  " + it.second })
            search.setHint(if (shown.isEmpty()) R.string.dialer_empty else R.string.dialer_search)
        }
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = filter()
        })
        filter()
        AlertDialog.Builder(this).setTitle(if (favorites) R.string.dialer_favorites else R.string.dialer_contacts)
            .setCustomTitle(search).setAdapter(adapter) { _, i -> fillNumber(shown[i].second) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun loadRecents() {
        val load = ++generation
        Thread {
            val list = runCatching { app.callLog.since(0, 120).sortedByDescending { it.date } }.getOrDefault(emptyList())
            val resolved = mutableMapOf<String, String?>()
            val names = list.map { entry ->
                entry.name ?: entry.num.takeIf { it.isNotBlank() }?.let { n ->
                    if (n !in resolved) resolved[n] = runCatching { app.contacts.nameFor(n) }.getOrNull()
                    resolved[n]
                }
            }
            val people = runCatching { app.contacts.all(withPhotos = false) }.getOrDefault(emptyList()).sortedBy { ContactSearch.fold(it.name) }
            val prepared = KeypadMatch.Index(people)
            main.post {
                if (isFinishing || isDestroyed || generation != load) return@post
                contacts = people
                index = prepared
                recentRows = list
                recentNames = names
                showMatches()
                showRecents(list, names)
            }
        }.start()
    }

    private fun showRecents(list: List<CallEntry>, names: List<String?>) {
        recents.removeAllViews()
        val visible = list.indices.filter { (filter == 0 || list[it].type == filter) &&
            (searchTerm.isBlank() || ContactSearch.matches(searchTerm, listOfNotNull(names[it]), listOf(list[it].num))) }
        if (visible.isEmpty()) {
            recents.addView(text(getString(if (searchTerm.isBlank() && filter == 0) R.string.dialer_recents_empty else R.string.dialer_no_calls), R.color.muted, 16f).apply { gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; setPadding(0,dp(40),0,0) })
            return
        }
        val groups = mutableListOf<MutableList<Int>>()
        for (i in visible) {
            val previous = groups.lastOrNull()?.firstOrNull()?.let(list::get)
            val e = list[i]
            if (previous == null || e.num.isBlank() || previous.num != e.num || previous.type != e.type ||
                previous.sub != e.sub || kotlin.math.abs(previous.date - e.date) !in 0L..3600000L ||
                DateUtils.formatDateTime(this, previous.date, DateUtils.FORMAT_SHOW_DATE) != DateUtils.formatDateTime(this, e.date, DateUtils.FORMAT_SHOW_DATE)) groups.add(mutableListOf())
            groups.last().add(i)
        }
        var day = ""
        for (group in groups) {
            val i = group.first()
            val e = list[i]
            val missed = e.type == CallLog.Calls.MISSED_TYPE
            val date = when {
                DateUtils.isToday(e.date) -> getString(R.string.dialer_today)
                else -> DateUtils.formatDateTime(this, e.date, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY)
            }
            if (date != day) {
                day = date
                recents.addView(text(day, R.color.muted, 13f).apply {
                    setPadding(dp(10),dp(12),0,dp(8)); setTypeface(typeface, Typeface.BOLD)
                })
            }
            val who = names[i] ?: e.num.ifEmpty { getString(R.string.unknown_caller) }
            val row = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12),dp(9),dp(4),dp(9))
                background = android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(getColor(R.color.muted)),
                    shape(R.color.surface, 18), null)
                setOnClickListener { if (e.num.isNotBlank()) fillNumber(e.num) }
                setOnLongClickListener { details(e, who, list.filter { it.num == e.num }); true }
            }
            row.addView(text(names[i]?.take(1)?.uppercase() ?: "", R.color.accent, 18f).apply {
                gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER; background = shape(R.color.background)
            }, LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(12) })
            if (names[i].isNullOrEmpty()) (row.getChildAt(0) as TextView).apply {
                val glyph = getDrawable(R.drawable.ic_ui_call)?.mutate()
                glyph?.setTint(getColor(if (missed) R.color.bad else R.color.muted))
                setCompoundDrawablesWithIntrinsicBounds(glyph, null, null, null); setPadding(dp(9),0,0,0)
            }
            val info = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            info.addView(text(who, if (missed) R.color.bad else R.color.text, 16f).apply {
                setTypeface(typeface, Typeface.BOLD); setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
            })
            val kind = getString(when (e.type) {
                CallLog.Calls.MISSED_TYPE -> R.string.call_type_missed
                CallLog.Calls.OUTGOING_TYPE -> R.string.call_type_out
                CallLog.Calls.REJECTED_TYPE -> R.string.call_type_rejected
                CallLog.Calls.BLOCKED_TYPE -> R.string.call_type_blocked
                else -> R.string.call_type_in
            })
            val sim = simName(e.sub)
            info.addView(text(listOfNotNull(kind, group.size.takeIf { it > 1 }?.let { "×$it" }, sim).joinToString(" · "), R.color.muted, 13f).apply {
                setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(0,dp(3),0,0)
            })
            row.addView(info, LinearLayout.LayoutParams(0,-2,1f))
            row.addView(text(DateUtils.formatDateTime(this, e.date, DateUtils.FORMAT_SHOW_TIME), R.color.muted, 12f))
            row.addView(action(R.drawable.ic_ui_chevron_right, R.string.dialer_details) {
                details(e, who, list.filter { it.num == e.num })
            })
            recents.addView(row, LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(3) })
        }
    }

    private fun details(e: CallEntry, who: String, records: List<CallEntry>) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(22),dp(12),dp(22),dp(16)) }
        val dialog = AlertDialog.Builder(this).setTitle(who).setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton(android.R.string.cancel,null).create()
        if (e.num.isNotBlank()) {
            if (who != e.num) box.addView(text(e.num, R.color.muted, 16f))
            fun option(title: Int, block: () -> Unit) {
                box.addView(text(getString(title), R.color.accent, 16f).apply {
                    gravity = Gravity.CENTER_VERTICAL; setOnClickListener { dialog.dismiss(); block() }
                }, LinearLayout.LayoutParams(-1, dp(48)))
            }
            option(R.string.call_keypad) { fillNumber(e.num) }
            option(R.string.dialer_message) {
                runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_SENDTO, Uri.fromParts("smsto",e.num,null))) }
                    .onFailure { Toast.makeText(this, it.javaClass.simpleName, Toast.LENGTH_SHORT).show() }
            }
            option(R.string.action_copy) {
                getSystemService(android.content.ClipboardManager::class.java).setPrimaryClip(android.content.ClipData.newPlainText("", e.num))
            }
            if (who == e.num) option(R.string.dialer_add) { addNumber(e.num) }
        }
        for (call in if (e.num.isBlank()) listOf(e) else records) {
            val stamp = DateUtils.formatDateTime(this, call.date, DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_DATE)
            val direction = getString(when (call.type) {
                2 -> R.string.call_type_out
                3 -> R.string.call_type_missed
                5 -> R.string.call_type_rejected
                6 -> R.string.call_type_blocked
                else -> R.string.call_type_in
            })
            box.addView(text(listOfNotNull(direction, simName(call.sub), stamp,
                if (call.dur > 0) DateUtils.formatElapsedTime(call.dur.toLong()) else null).joinToString(" · "), R.color.text, 14f)
                .apply { setPadding(0,dp(10),0,dp(10)) })
        }
        dialog.show()
    }

    private val simNames by lazy {
        runCatching { app.sims.sims() }.getOrDefault(emptyList()).takeIf { it.size > 1 }
            ?.associate { it.optInt("sub") to it.optString("name") } ?: emptyMap()
    }
    private fun simName(sub: Int?): String? = sub?.let { simNames[it] }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun text(t: String, colorId: Int, size: Float) = TextView(this).apply {
        text = t; textSize = size; setTextColor(getColor(colorId)); textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    private fun callButton(t: String, onClick: () -> Unit) = Button(this).apply {
        text = t; isAllCaps = false; textSize = 15f; setTextColor(getColor(R.color.background)); setSingleLine()
        setCompoundDrawablesRelativeWithIntrinsicBounds(getDrawable(R.drawable.ic_ui_call)?.mutate()?.apply { setTint(getColor(R.color.background)) }, null, null, null)
        compoundDrawablePadding = dp(6)
        background = shape(R.color.accent, 32)
        layoutParams = LinearLayout.LayoutParams(0, dp(56), 1f).apply { setMargins(dp(6), dp(6), dp(6), dp(6)) }
        minWidth = dp(96); setPadding(dp(16), 0, dp(16), 0)
        setOnClickListener { onClick() }
    }
}
