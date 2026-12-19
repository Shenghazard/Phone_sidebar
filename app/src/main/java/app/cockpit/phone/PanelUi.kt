package app.cockpit.phone

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.text.TextUtils
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.cockpit.phone.Ui.dp

/**
 * The panel: three swipeable pages (Glance, Shelf, Apps). It reopens on the page used last.
 * Built in code to stay tiny; hosted by PanelActivity so it gets real window blur and clipboard access.
 */
/** What hosts the panel: the floating PanelActivity, or an overlay window when ColorOS blocks the activity. */
interface PanelHost {
    val ctx: android.content.Context
    fun close()
    fun fade(alpha: Float)
    fun pickShortcut()
    /** Android only lets a focused window read the clipboard; run [block] while the panel briefly has focus. */
    fun withFocus(block: () -> Unit)
}

class PanelUi(private val host: PanelHost, private val prefs: Prefs) {

    private val ctx = host.ctx
    private val onClose: () -> Unit = { host.close() }
    val root: LinearLayout = Ui.col(ctx, 12).apply { setPadding(ctx.dp(16), ctx.dp(16), ctx.dp(16), ctx.dp(14)) }

    private val title = Ui.text(ctx, "", 17f, light = true)
    private val tabs = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL }
    private val content = FrameLayout(ctx)
    private val dots = LinearLayout(ctx).apply { gravity = Gravity.CENTER }
    private var page = prefs.lastPage.coerceIn(0, 3)
    private val names = listOf("Cockpit", "Shelf", "Shortcuts", "Games")
    private val tabNames = listOf("Glance", "Shelf", "Apps", "Games")

    // Glance views (kept so refresh() can update without rebuilding)
    private var glance: GlanceViews? = null

    init {
        root.addView(Ui.row(ctx, 8).apply {
            addView(title, Ui.weighted())
            addView(tabs)
        })
        root.addView(content)
        root.addView(dots)
        show(page, 0)
    }

    /** Called by PanelActivity when a horizontal swipe ends: -1 = swiped left (next page). */
    fun swipe(dir: Int) { val n = page + dir; if (n in 0..3) show(n, dir) }

    fun show(p: Int, dir: Int) {
        page = p.coerceIn(0, 3)
        prefs.lastPage = page
        title.text = names[page]
        tabs.removeAllViews()
        tabNames.forEachIndexed { i, n ->
            tabs.addView(Ui.text(ctx, n, 12f, if (i == page) Ui.CYAN else Ui.MUTED).apply {
                setPadding(ctx.dp(5), ctx.dp(4), ctx.dp(5), ctx.dp(4))
                setOnClickListener { show(i, if (i > page) 1 else -1) }
            })
        }
        dots.removeAllViews()
        repeat(4) { i ->
            dots.addView(View(ctx).apply { background = Ui.circle(ctx, if (i == page) Ui.CYAN else Color.parseColor("#40FFFFFF"), Color.TRANSPARENT) },
                LinearLayout.LayoutParams(ctx.dp(6), ctx.dp(6)).apply { marginStart = ctx.dp(4); marginEnd = ctx.dp(4) })
        }
        val v = when (page) { 0 -> glancePage(); 1 -> shelfPage(); 2 -> appsPage(); else -> gamesPage() }
        content.removeAllViews()
        content.addView(v)
        if (dir != 0) {
            v.translationX = dir * ctx.dp(36).toFloat(); v.alpha = 0f
            v.animate().translationX(0f).alpha(1f).setDuration(220).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        }
        refresh()
    }

    fun refresh() { if (page == 0) refreshGlance() }

    // ================================================================== Glance

    private class GlanceViews(
        val heatDot: TextView, val battery: RingView, val storage: RingView, val screen: RingView,
        val status: TextView, val buds: TextView, val alarm: TextView,
        val cardSub: TextView, val off: TextView, val used: TextView, val drain: TextView, val unlocks: TextView,
        val chart: ChartView, val left: TextView,
    )

    private fun glancePage(): View {
        val col = Ui.col(ctx, 10)
        val heatDot = Ui.cap(ctx, "")
        col.addView(LinearLayout(ctx).apply { gravity = Gravity.END; addView(heatDot) })
        val battery = RingView(ctx, 74, Ui.CYAN)
        val storage = RingView(ctx, 74, Ui.NEUTRAL)
        val screen = RingView(ctx, 74, Ui.NEUTRAL)
        col.addView(LinearLayout(ctx).apply {
            gravity = Gravity.CENTER
            listOf(battery, storage, screen).forEachIndexed { i, r ->
                addView(r, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = ctx.dp(14) })
            }
            setOnClickListener { if (!Stats.hasUsageAccess(ctx)) { Actions.usageSettings(ctx); onClose() } }
        })
        val status = Ui.text(ctx, "", 12.5f).apply { setPadding(ctx.dp(14), ctx.dp(9), ctx.dp(14), ctx.dp(9)) }
        col.addView(status)
        val buds = Ui.text(ctx, "–", 12.5f); val alarm = Ui.text(ctx, "–", 12.5f)
        col.addView(Ui.row(ctx, 8).apply {
            addView(chip("Earbuds", buds) { Actions.bluetooth(ctx); onClose() }, Ui.weighted())
            addView(chip("Alarm", alarm) { Actions.start(ctx, Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)); onClose() }, Ui.weighted())
        })
        // Since-last-charge card
        val card = Ui.col(ctx, 8).apply {
            background = Ui.lens(ctx, 18)
            setPadding(ctx.dp(12), ctx.dp(11), ctx.dp(12), ctx.dp(11))
        }
        val cardSub = Ui.cap(ctx, "")
        card.addView(Ui.row(ctx, 8).apply { addView(Ui.text(ctx, "Since last charge", 14f), Ui.weighted()); addView(cardSub) })
        val off = Ui.text(ctx, "–", 13f); val used = Ui.text(ctx, "–", 13f)
        val drain = Ui.text(ctx, "–", 13f); val unlocks = Ui.text(ctx, "–", 13f)
        card.addView(GridLayout(ctx).apply {
            columnCount = 2
            listOf("Off charger" to off, "Used" to used, "Drain" to drain, "Unlocks" to unlocks).forEach { (t, v) ->
                addView(Ui.col(ctx, 2).apply {
                    background = Ui.lens(ctx, 12)
                    setPadding(ctx.dp(9), ctx.dp(7), ctx.dp(9), ctx.dp(7))
                    addView(Ui.cap(ctx, t)); addView(v)
                }, GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f)).apply {
                    width = 0; setMargins(ctx.dp(2), ctx.dp(2), ctx.dp(2), ctx.dp(2))
                })
            }
        })
        card.addView(Ui.cap(ctx, "Battery today"))
        val chart = ChartView(ctx)
        card.addView(chart, LinearLayout.LayoutParams(-1, ctx.dp(44)))
        val left = Ui.text(ctx, "", 12.5f)
        card.addView(left)
        col.addView(card)
        glance = GlanceViews(heatDot, battery, storage, screen, status, buds, alarm, cardSub, off, used, drain, unlocks, chart, left)
        return FrameLayout(ctx).apply { addView(col) }
    }

    private fun refreshGlance() {
        val g = glance ?: return
        val b = Stats.battery(ctx)
        val heat = Stats.heat(ctx, b.tempC)
        g.heatDot.text = "● %.0f°".format(b.tempC); g.heatDot.setTextColor(heat.color)
        g.battery.color = heat.color
        g.battery.percent = b.pct.toFloat(); g.battery.label = "${b.pct}%"; g.battery.sub = "battery"
        val (sp, _) = Stats.storage()
        g.storage.percent = sp.toFloat(); g.storage.label = "$sp%"; g.storage.sub = "storage"
        val mins = Stats.screenMinutes(ctx)
        g.screen.percent = ((mins ?: 0) / 360f * 100f)
        g.screen.label = when { mins == null -> "–"; mins >= 60 -> "${mins / 60}h"; else -> "${mins}m" }
        g.screen.sub = if (mins == null) "allow" else "screen"
        val hint = Stats.timeHint(ctx, prefs, b)
        g.status.text = buildString {
            append(heat.label); append(" · ")
            if (heat != Heat.COOL) append(heat.note)
            else { if (b.charging && b.watts > 0) append("${b.watts} W · "); append(hint) }
        }
        g.status.setTextColor(heat.color)
        g.status.background = Ui.lens(ctx, 16, Ui.alpha(heat.color, 0x14), Ui.alpha(heat.color, 0x73))
        g.buds.text = Stats.earbudsInfo(ctx)?.let { (n, l) -> if (l != null) "$l% · $n" else n } ?: "None"
        g.alarm.text = Stats.nextAlarm(ctx)

        val sc = Stats.sinceCharge(ctx, prefs, b)
        if (sc == null) {
            g.cardSub.text = if (b.charging) "CHARGING" else "WAITING FOR UNPLUG"
            g.off.text = "–"; g.used.text = "–"; g.drain.text = "–"; g.unlocks.text = prefs.unlocks.toString()
        } else {
            g.cardSub.text = "UNPLUGGED " + Stats.clock(prefs.unplugAt)
            g.off.text = Stats.dur(sc.offMs); g.used.text = "${sc.used}%"
            g.drain.text = sc.drainPerHour?.let { "%.1f %% / h".format(it) } ?: "–"
            g.unlocks.text = sc.unlocks.toString()
        }
        g.chart.points = prefs.samples()
        g.left.text = when {
            b.charging -> (if (b.watts > 0) "${b.watts} W · " else "") + hint.replaceFirstChar { it.uppercase() }
            sc?.leftMs != null -> "About ${Stats.dur(sc.leftMs)} left at this rate"
            else -> "Time left shows after about 30 minutes off the charger"
        }
    }

    private fun chip(title: String, value: TextView, click: () -> Unit) = Ui.col(ctx, 3).apply {
        background = Ui.lens(ctx, 14)
        setPadding(ctx.dp(10), ctx.dp(8), ctx.dp(10), ctx.dp(8))
        addView(Ui.cap(ctx, title))
        value.maxLines = 1; value.ellipsize = TextUtils.TruncateAt.END
        addView(value)
        setOnClickListener { click() }
    }

    // ================================================================== Shelf

    private fun shelfPage(): View {
        val col = Ui.col(ctx, 8)
        col.addView(Ui.row(ctx, 8).apply {
            addView(Ui.cap(ctx, "Kept after restart", Ui.MUTED), Ui.weighted())
            addView(pillButton("+ Save clipboard") { host.withFocus { saveClipboard(); show(1, 0) } })
        })
        val clips = prefs.shelf()
        val shots = latestScreenshots(2)
        if (clips.isEmpty() && shots.isEmpty()) {
            col.addView(Ui.text(ctx, "Copy something, then open this panel: it's saved here. Or use Share > Cockpit shelf from any app.", 12.5f, Ui.MUTED))
        }
        clips.forEach { c -> col.addView(clipRow(c)) }
        shots.forEach { uri -> col.addView(shotRow(uri)) }
        col.addView(Ui.text(ctx, "Tap to copy · hold and drag into an app · pinned clips never clear", 11f, Ui.MUTED))
        return FrameLayout(ctx).apply {
            addView(android.widget.ScrollView(ctx).apply { addView(col); isVerticalScrollBarEnabled = false },
                FrameLayout.LayoutParams(-1, ctx.dp(380).coerceAtMost((ctx.resources.displayMetrics.heightPixels * 0.55f).toInt())))
        }
    }

    private fun pillButton(label: String, click: () -> Unit) = Ui.text(ctx, label, 11.5f).apply {
        background = Ui.lens(ctx, 14, Color.parseColor("#14FFFFFF"), Color.parseColor("#33FFFFFF"))
        setPadding(ctx.dp(11), ctx.dp(6), ctx.dp(11), ctx.dp(6))
        setOnClickListener { click() }
    }

    fun saveClipboard(quiet: Boolean = false): Boolean {
        val t = runCatching {
            ctx.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()
        }.getOrNull()?.trim()
        if (t.isNullOrBlank() || t.length > 5_000) { if (!quiet) Actions.toast(ctx, "Clipboard is empty"); return false }
        val added = prefs.addClip(t, null)
        if (!quiet) Actions.toast(ctx, if (added) "Saved to shelf" else "Already on the shelf")
        return added
    }

    private fun clipRow(c: Prefs.Clip): View = Ui.row(ctx, 8).apply {
        background = Ui.lens(ctx, 14, if (c.pinned) Color.parseColor("#145EF2FF") else Ui.LENS,
            if (c.pinned) Color.parseColor("#8C5EF2FF") else Color.parseColor("#1AFFFFFF"))
        setPadding(ctx.dp(11), ctx.dp(9), ctx.dp(8), ctx.dp(9))
        val isImage = c.text == null && c.image != null
        if (isImage) addView(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = Ui.lens(ctx, 8)
            runCatching { setImageBitmap(ctx.contentResolver.loadThumbnail(Uri.parse(c.image), android.util.Size(96, 96), null)) }
        }, LinearLayout.LayoutParams(ctx.dp(34), ctx.dp(34)))
        addView(Ui.text(ctx, if (isImage) "Shared image" else (if (c.pinned) "📌 " else "") + c.text, 12.5f,
            if (c.pinned) Ui.TEXT else Color.parseColor("#C9D3DE")).apply {
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }, Ui.weighted())
        addView(Ui.cap(ctx, if (c.pinned) "Unpin" else "Pin", Ui.CYAN).apply {
            setPadding(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
            setOnClickListener { prefs.togglePin(c); show(1, 0) }
        })
        addView(Ui.cap(ctx, "↗").apply {
            setPadding(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
            contentDescription = "Share"
            setOnClickListener {
                val i = if (isImage) Intent(Intent.ACTION_SEND).setType("image/*").putExtra(Intent.EXTRA_STREAM, Uri.parse(c.image)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                else Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, c.text)
                ctx.startActivity(Intent.createChooser(i, "Send to").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        })
        addView(Ui.cap(ctx, "✕").apply {
            setPadding(ctx.dp(6), ctx.dp(6), ctx.dp(4), ctx.dp(6))
            contentDescription = "Remove"
            setOnClickListener { prefs.remove(c); show(1, 0) }
        })
        setOnClickListener {
            if (!isImage) {
                ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Cockpit", c.text))
                Actions.toast(ctx, "Copied")
            }
        }
        setOnLongClickListener { v ->
            val data = if (isImage) ClipData("Image", arrayOf("image/*"), ClipData.Item(Uri.parse(c.image)))
            else ClipData("Cockpit", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN), ClipData.Item(c.text))
            startDrag(v, data)
        }
    }

    private fun shotRow(uri: Uri): View = Ui.row(ctx, 10).apply {
        background = Ui.lens(ctx, 14)
        setPadding(ctx.dp(9), ctx.dp(8), ctx.dp(10), ctx.dp(8))
        addView(ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true; background = Ui.lens(ctx, 8)
            runCatching { setImageBitmap(ctx.contentResolver.loadThumbnail(uri, android.util.Size(120, 120), null)) }
        }, LinearLayout.LayoutParams(ctx.dp(40), ctx.dp(40)))
        addView(Ui.col(ctx, 2).apply {
            addView(Ui.text(ctx, "Screenshot", 12.5f))
            addView(Ui.cap(ctx, "Today · tap to send"))
        }, Ui.weighted())
        setOnClickListener { onClose(); Actions.shareImageToClaude(ctx, uri) }
        setOnLongClickListener { v -> startDrag(v, ClipData("Screenshot", arrayOf("image/*"), ClipData.Item(uri))) }
    }

    /** Drag a clip into whatever app is beside or behind the panel. The panel fades so you can see the target. */
    private fun startDrag(v: View, data: ClipData): Boolean {
        val ok = v.startDragAndDrop(data, View.DragShadowBuilder(v), null, View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
        if (ok) {
            host.fade(0.25f)
            v.setOnDragListener { _, e ->
                if (e.action == android.view.DragEvent.ACTION_DRAG_ENDED) {
                    host.fade(1f)
                    if (e.result) onClose()
                }
                true
            }
        }
        return true
    }

    private fun latestScreenshots(max: Int): List<Uri> {
        if (ctx.checkSelfPermission(android.Manifest.permission.READ_MEDIA_IMAGES) != android.content.pm.PackageManager.PERMISSION_GRANTED) return emptyList()
        val since = (System.currentTimeMillis() - 86_400_000L) / 1000
        val out = ArrayList<Uri>()
        runCatching {
            ctx.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.Images.Media._ID),
                "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?",
                arrayOf(since.toString(), "%Screenshots%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { c ->
                while (c.moveToNext() && out.size < max) out.add(ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)))
            }
        }
        return out
    }

    // ================================================================== Apps

    private fun appsPage(): View {
        val col = Ui.col(ctx, 8)
        val list = prefs.shortcuts
        list.forEach { s ->
            col.addView(Ui.row(ctx, 12).apply {
                background = Ui.lens(ctx, 16)
                setPadding(ctx.dp(11), ctx.dp(9), ctx.dp(11), ctx.dp(9))
                addView(ImageView(ctx).apply {
                    val bmp = s.iconPng?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
                    if (bmp != null) setImageBitmap(bmp) else setImageDrawable(Actions.icon(ctx, s.pkg))
                }, LinearLayout.LayoutParams(ctx.dp(34), ctx.dp(34)))
                addView(Ui.col(ctx, 2).apply {
                    addView(Ui.text(ctx, s.name, 13.5f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(Ui.cap(ctx, Actions.label(ctx, s.pkg) + " shortcut"))
                }, Ui.weighted())
                setOnClickListener {
                    onClose()
                    runCatching { ctx.startActivity(Intent.parseUri(s.intentUri, 0).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { Actions.toast(ctx, "That shortcut no longer works") }
                }
                setOnLongClickListener {
                    prefs.shortcuts = prefs.shortcuts.filterNot { it == s }
                    Actions.toast(ctx, "Shortcut removed"); show(2, 0); true
                }
            })
        }
        if (list.size < Prefs.MAX_SHORTCUTS) col.addView(pillButton("+ Add a shortcut (a chat, a route, a note…)") { host.pickShortcut() })
        if (list.isNotEmpty()) col.addView(Ui.text(ctx, "Hold a shortcut to remove it.", 11f, Ui.MUTED))
        col.addView(pinsRow())
        return FrameLayout(ctx).apply { addView(col) }
    }

    // ================================================================== Games

    private fun gamesPage(): View {
        val col = Ui.col(ctx, 8)
        if (!Stats.hasUsageAccess(ctx)) {
            col.addView(Ui.text(ctx, "Allow usage access so Cockpit can see when you play.", 12.5f, Ui.MUTED))
            col.addView(pillButton("Allow usage access") { Actions.usageSettings(ctx); onClose() })
            return FrameLayout(ctx).apply { addView(col) }
        }
        val today = Games.todayPlay(ctx)
        val hist = Games.history(prefs)
        val games = (today.keys + hist.map { it.pkg } + Games.installed(ctx)).distinct()
            .filter { Actions.icon(ctx, it) != null }
            .sortedWith(compareByDescending<String> { today[it] ?: 0L }.thenByDescending { p -> hist.firstOrNull { it.pkg == p }?.start ?: 0L })
            .take(5)
        val total = today.values.sum()
        col.addView(Ui.row(ctx, 8).apply {
            addView(Ui.cap(ctx, if (total > 0) "Played today · ${Stats.dur(total)}" else "No games yet today"), Ui.weighted())
        })
        if (games.isEmpty()) col.addView(Ui.text(ctx, "No games found. Apps that call themselves games show up here.", 12.5f, Ui.MUTED))
        games.forEach { pkg ->
            val last = hist.firstOrNull { it.pkg == pkg }
            col.addView(Ui.row(ctx, 12).apply {
                background = Ui.lens(ctx, 16)
                setPadding(ctx.dp(11), ctx.dp(9), ctx.dp(11), ctx.dp(9))
                addView(ImageView(ctx).apply { setImageDrawable(Actions.icon(ctx, pkg)) }, LinearLayout.LayoutParams(ctx.dp(36), ctx.dp(36)))
                addView(Ui.col(ctx, 2).apply {
                    addView(Ui.text(ctx, Actions.label(ctx, pkg), 13.5f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    val parts = mutableListOf<String>()
                    today[pkg]?.takeIf { it >= 60_000 }?.let { parts += "today ${Stats.dur(it)}" }
                    last?.let { parts += "last " + Stats.dur(it.ms) + " · " + (if (it.charged) "charging" else "${it.usedPct}%") }
                    addView(Ui.cap(ctx, parts.joinToString(" · ").ifEmpty { "not played recently" }, last?.heat?.takeIf { it != Heat.COOL }?.color ?: Ui.MUTED).apply {
                        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    })
                }, Ui.weighted())
                setOnClickListener { openApp(pkg) }
                setOnLongClickListener { openApp(pkg, ask = true); true }
            })
        }
        col.addView(pillButton("Open Game Assistant") { onClose(); Games.openGameAssistant(ctx) })
        return FrameLayout(ctx).apply { addView(col) }
    }

    // ================================================================== Float / Split / Full screen

    /** Tap: use the remembered mode, else ask. Hold: always ask (and the choice can be re-remembered). */
    private fun openApp(pkg: String, ask: Boolean = false) {
        val m = if (ask) null else prefs.openMode(pkg)
        if (m != null) { onClose(); Actions.open(ctx, pkg, m, prefs.tabLeft); return }
        showChooser(pkg)
    }

    private fun showChooser(pkg: String) {
        content.findViewWithTag<View>("chooser")?.let { content.removeView(it) }
        var always = prefs.openMode(pkg) != null
        val scrim = FrameLayout(ctx).apply {
            tag = "chooser"
            setBackgroundColor(Color.parseColor("#B305060A"))
            setOnClickListener { content.removeView(this) }
        }
        val card = Ui.col(ctx, 8).apply {
            background = Ui.lens(ctx, 20, Color.parseColor("#F00A0E16"), Color.parseColor("#595EF2FF"))
            setPadding(ctx.dp(12), ctx.dp(12), ctx.dp(12), ctx.dp(10))
            isClickable = true // taps on the card don't fall through to the scrim
        }
        card.addView(Ui.row(ctx, 10).apply {
            addView(ImageView(ctx).apply { setImageDrawable(Actions.icon(ctx, pkg)) }, LinearLayout.LayoutParams(ctx.dp(28), ctx.dp(28)))
            addView(Ui.text(ctx, Actions.label(ctx, pkg), 14f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }, Ui.weighted())
        })
        OpenMode.entries.forEach { mode ->
            card.addView(Ui.row(ctx, 12).apply {
                background = Ui.lens(ctx, 14)
                setPadding(ctx.dp(12), ctx.dp(9), ctx.dp(12), ctx.dp(9))
                addView(Ui.text(ctx, mode.glyph, 20f, Ui.CYAN))
                addView(Ui.col(ctx, 2).apply {
                    addView(Ui.text(ctx, mode.label, 13.5f))
                    addView(Ui.text(ctx, mode.hint, 11f, Ui.MUTED))
                }, Ui.weighted())
                setOnClickListener {
                    prefs.setOpenMode(pkg, if (always) mode else null)
                    onClose()
                    Actions.open(ctx, pkg, mode, prefs.tabLeft)
                }
            })
        }
        val tick = Ui.cap(ctx, "")
        fun paintTick() { tick.text = (if (always) "☑ " else "☐ ") + "ALWAYS DO THIS · HOLD THE APP TO CHANGE" }
        paintTick()
        tick.setPadding(ctx.dp(4), ctx.dp(4), ctx.dp(4), ctx.dp(2))
        tick.setOnClickListener { always = !always; paintTick() }
        card.addView(tick)
        scrim.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { marginStart = ctx.dp(6); marginEnd = ctx.dp(6) })
        content.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        card.scaleX = 0.92f; card.scaleY = 0.92f; card.alpha = 0f
        card.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(180).setInterpolator(android.view.animation.DecelerateInterpolator()).start()
    }

    private fun pinsRow(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, ctx.dp(4), 0, 0)
        val size = ctx.dp(38)
        prefs.pins.take(5).forEach { pkg ->
            addView(ImageView(ctx).apply {
                setImageDrawable(Actions.icon(ctx, pkg))
                contentDescription = Actions.label(ctx, pkg)
                setOnClickListener { openApp(pkg) }
                setOnLongClickListener { openApp(pkg, ask = true); true }
            }, LinearLayout.LayoutParams(size, size).apply { marginEnd = ctx.dp(10) })
        }
        if (prefs.pins.isEmpty()) addView(Ui.text(ctx, "Pin apps in the Cockpit app", 11.5f, Ui.MUTED).apply {
            setOnClickListener { onClose(); ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }, Ui.weighted())
        else addView(View(ctx), Ui.weighted())
        addView(Ui.text(ctx, "✳", 18f, Color.parseColor("#05060A")).apply {
            gravity = Gravity.CENTER
            background = Ui.circle(ctx, Ui.TEXT, Color.TRANSPARENT)
            contentDescription = "Ask Claude"
            setOnClickListener { onClose(); Actions.askClaude(ctx) }
        }, LinearLayout.LayoutParams(size, size))
    }
}

