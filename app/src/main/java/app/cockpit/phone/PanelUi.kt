package app.cockpit.phone

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.provider.MediaStore
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import app.cockpit.phone.Ui.dp

/** The glass panel that slides out of the tab (folded) or the dock (unfolded). Built in code to stay tiny. */
class PanelUi(
    private val ctx: Context,
    private val prefs: Prefs,
    private val unfolded: Boolean,
    private val onClose: () -> Unit,
    private val onDragStart: () -> Unit,
) {
    val root: LinearLayout = Ui.col(ctx, 10).apply {
        background = Ui.glass(ctx)
        setPadding(ctx.dp(14), ctx.dp(14), ctx.dp(14), ctx.dp(14))
        elevation = ctx.dp(12).toFloat()
    }

    private val headerSub = Ui.cap(ctx, "", Ui.CYAN)
    private val battery = RingView(ctx, 70, Ui.CYAN)
    private val temp = RingView(ctx, 70, Ui.AMBER)
    private val storage = RingView(ctx, 70, Ui.ROSE)
    private val buds = Ui.text(ctx, "–", 12f)
    private val screen = Ui.text(ctx, "–", 12f)
    private val alarm = Ui.text(ctx, "–", 12f)
    private val media = FrameLayout(ctx)
    private val shelfRow = Ui.row(ctx, 7)
    private val toggles = Ui.row(ctx, 6)

    init {
        // Header
        root.addView(Ui.row(ctx, 8).apply {
            addView(Ui.text(ctx, "Cockpit", 17f, light = true), Ui.weighted())
            addView(headerSub)
        })
        // Rings
        root.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            listOf(battery, temp, storage).forEachIndexed { i, r ->
                addView(r, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    if (i > 0) marginStart = ctx.dp(16)
                })
            }
        })
        // Chips: earbuds / screen time / alarm
        root.addView(Ui.row(ctx, 7).apply {
            addView(chip("Earbuds", buds) { Actions.bluetooth(ctx); onClose() }, Ui.weighted())
            addView(chip("Screen", screen) { if (!Stats.hasUsageAccess(ctx)) { Actions.usageSettings(ctx); onClose() } }, Ui.weighted())
            addView(chip("Alarm", alarm) { Actions.start(ctx, Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS)); onClose() }, Ui.weighted())
        })
        // Toggles
        root.addView(toggles)
        // App pairs first when unfolded: that's what the big screen is for
        if (unfolded) root.addView(pairsSection())
        // Now playing
        root.addView(media)
        // Shelf
        root.addView(Ui.row(ctx, 6).apply {
            addView(Ui.cap(ctx, "Shelf · clips and screenshots"), Ui.weighted())
            addView(Ui.cap(ctx, "+ Save clip", Ui.CYAN).apply {
                setPadding(ctx.dp(6), ctx.dp(4), 0, ctx.dp(4))
                setOnClickListener { ClipGrabActivity.grab(ctx); onClose() }
            })
        })
        root.addView(shelfRow)
        // Pins + Ask Claude
        root.addView(pinsRow())
        buildToggles()
    }

    private fun chip(title: String, value: TextView, click: () -> Unit) = Ui.col(ctx, 3).apply {
        background = Ui.lens(ctx, 14)
        setPadding(ctx.dp(9), ctx.dp(8), ctx.dp(9), ctx.dp(8))
        addView(Ui.cap(ctx, title))
        value.maxLines = 1; value.ellipsize = TextUtils.TruncateAt.END
        addView(value)
        setOnClickListener { click() }
    }

    private fun buildToggles() {
        toggles.removeAllViews()
        fun t(label: String, on: Boolean, act: () -> Unit) = Ui.text(ctx, label, 9.5f, if (on) Ui.CYAN else Ui.TEXT, mono = true).apply {
            gravity = Gravity.CENTER
            background = Ui.circle(ctx, if (on) Color.parseColor("#295EF2FF") else Color.parseColor("#12FFFFFF"),
                if (on) Color.parseColor("#8C5EF2FF") else Color.parseColor("#24FFFFFF"))
            setOnClickListener { act() }
        }
        val size = ctx.dp(44)
        val items = listOf(
            t("WIFI", false) { Actions.wifi(ctx); onClose() },
            t("BT", false) { Actions.bluetooth(ctx); onClose() },
            t("DND", Actions.dndOn(ctx)) { Actions.toggleDnd(ctx); buildToggles() },
            t("TORCH", Actions.torchOn) { Actions.toggleTorch(ctx); buildToggles() },
            t("ROTATE", Actions.autoRotateOn(ctx)) { Actions.toggleRotate(ctx); buildToggles() },
        )
        toggles.gravity = Gravity.CENTER
        items.forEach { toggles.addView(it, LinearLayout.LayoutParams(size, size)) }
    }

    private fun pairsSection(): View = Ui.col(ctx, 6).apply {
        addView(Ui.row(ctx, 6).apply {
            addView(Ui.cap(ctx, "App pairs · tap to open side by side"), Ui.weighted())
            addView(Ui.cap(ctx, "+ Save current", Ui.CYAN).apply {
                setPadding(ctx.dp(6), ctx.dp(4), 0, ctx.dp(4))
                setOnClickListener { saveCurrentPair() }
            })
        })
        val pairs = prefs.pairs
        if (pairs.isEmpty()) addView(Ui.text(ctx, "Open two apps side by side, then tap “Save current”.", 11.5f, Ui.MUTED))
        pairs.forEach { p ->
            addView(Ui.row(ctx, 10).apply {
                background = Ui.lens(ctx, 14)
                setPadding(ctx.dp(10), ctx.dp(8), ctx.dp(10), ctx.dp(8))
                addView(pairIcon(p.a, p.b))
                addView(Ui.text(ctx, p.name.ifBlank { "${Actions.label(ctx, p.a)} + ${Actions.label(ctx, p.b)}" }, 12.5f).apply {
                    maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                }, Ui.weighted())
                setOnClickListener { onClose(); Actions.openPair(ctx, p.a, p.b) }
                setOnLongClickListener {
                    prefs.pairs = prefs.pairs.filterNot { it == p }
                    Actions.toast(ctx, "Pair removed"); onClose(); true
                }
            })
        }
    }

    private fun pairIcon(a: String, b: String) = LinearLayout(ctx).apply {
        listOf(a, b).forEach { pkg ->
            addView(ImageView(ctx).apply { setImageDrawable(Actions.icon(ctx, pkg)) }, LinearLayout.LayoutParams(ctx.dp(22), ctx.dp(22)).apply { marginEnd = ctx.dp(2) })
        }
    }

    private fun saveCurrentPair() {
        if (!Stats.hasUsageAccess(ctx)) { Actions.usageSettings(ctx); Actions.toast(ctx, "Allow usage access to save pairs"); onClose(); return }
        val two = Stats.recentTwoApps(ctx)
        if (two.size < 2) { Actions.toast(ctx, "Open two apps first"); return }
        prefs.pairs = (listOf(Prefs.Pair(two[0], two[1], "")) + prefs.pairs).distinctBy { it.a + it.b }
        Actions.toast(ctx, "Saved ${Actions.label(ctx, two[0])} + ${Actions.label(ctx, two[1])}")
        onClose()
    }

    private fun pinsRow(): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val size = ctx.dp(36)
        prefs.pins.take(5).forEach { pkg ->
            addView(ImageView(ctx).apply {
                setImageDrawable(Actions.icon(ctx, pkg))
                contentDescription = Actions.label(ctx, pkg)
                setOnClickListener { onClose(); Actions.launch(ctx, pkg) }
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

    // ------------------------------------------------------------------ refresh

    fun refresh() { refreshStats(); refreshMedia(); refreshShelf() }

    fun refreshStats() {
        val b = Stats.battery(ctx)
        battery.percent = b.pct.toFloat(); battery.label = "${b.pct}%"; battery.sub = "battery"
        // Ring fills 0% at 25 °C and 100% at 48 °C (where phones start throttling)
        temp.percent = ((b.tempC - 25f) / 23f * 100f); temp.label = "%.0f°".format(b.tempC); temp.sub = "temp"
        val (sp, _) = Stats.storage()
        storage.percent = sp.toFloat(); storage.label = "$sp%"; storage.sub = "storage"
        headerSub.text = when {
            b.charging && b.fullInMs > 0 -> {
                val m = b.fullInMs / 60_000
                (if (b.watts > 0) "● ${b.watts}W · " else "● ") + "FULL IN " + (if (m >= 60) "${m / 60}H ${m % 60}M" else "${m}M")
            }
            b.charging -> "● CHARGING"
            else -> "RAM " + Stats.ram(ctx)
        }
        buds.text = Stats.earbuds(ctx) ?: "None"
        screen.text = Stats.screenTime(ctx)
        alarm.text = Stats.nextAlarm(ctx)
    }

    fun refreshMedia() {
        media.removeAllViews()
        val now = Media.current(ctx)
        if (now == null) {
            if (!Media.allowed(ctx)) media.addView(Ui.text(ctx, "Tap to allow music controls", 11.5f, Ui.MUTED).apply {
                setPadding(ctx.dp(2), ctx.dp(2), 0, ctx.dp(2))
                setOnClickListener { onClose(); Actions.listenerSettings(ctx) }
            })
            media.visibility = if (Media.allowed(ctx)) View.GONE else View.VISIBLE
            return
        }
        media.visibility = View.VISIBLE
        val row = Ui.row(ctx, 10).apply {
            background = Ui.lens(ctx, 14)
            setPadding(ctx.dp(10), ctx.dp(9), ctx.dp(10), ctx.dp(9))
            addView(ImageView(ctx).apply {
                if (now.art != null) setImageBitmap(now.art) else background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR, intArrayOf(Ui.ROSE, Color.parseColor("#5865F2"))).apply { cornerRadius = ctx.dp(9).toFloat() }
                scaleType = ImageView.ScaleType.CENTER_CROP
                clipToOutline = true
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, ctx.dp(9).toFloat())
                }
            }, LinearLayout.LayoutParams(ctx.dp(38), ctx.dp(38)))
            addView(Ui.col(ctx, 3).apply {
                addView(Ui.text(ctx, now.title, 12.5f).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                addView(Ui.cap(ctx, listOf(now.artist, now.app).filter { it.isNotBlank() }.joinToString(" · ")).apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
            }, Ui.weighted())
            val tc = now.controller.transportControls
            fun b(s: String, a: () -> Unit) = Ui.text(ctx, s, 15f).apply { setPadding(ctx.dp(5), ctx.dp(4), ctx.dp(5), ctx.dp(4)); setOnClickListener { a() } }
            addView(b("⏮") { tc.skipToPrevious() })
            addView(b(if (now.playing) "⏸" else "▶") { if (now.playing) tc.pause() else tc.play() })
            addView(b("⏭") { tc.skipToNext() })
        }
        media.addView(row)
    }

    fun refreshShelf() {
        shelfRow.removeAllViews()
        val clips = prefs.shelf().filter { it.text != null }.take(if (unfolded) 2 else 1)
        val shots = latestScreenshots(if (clips.isEmpty()) 4 else 2)
        if (clips.isEmpty() && shots.isEmpty()) {
            shelfRow.addView(Ui.text(ctx, "Copied text and screenshots from today land here.", 11.5f, Ui.MUTED))
            return
        }
        clips.forEach { c ->
            shelfRow.addView(Ui.text(ctx, "“${c.text}”", 11f, Color.parseColor("#C9D3DE")).apply {
                maxLines = 3; ellipsize = TextUtils.TruncateAt.END
                background = Ui.lens(ctx, 14, stroke = if (c.pinned) Color.parseColor("#8C5EF2FF") else Color.parseColor("#1AFFFFFF"))
                setPadding(ctx.dp(9), ctx.dp(8), ctx.dp(9), ctx.dp(8))
                setOnClickListener {
                    ctx.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Cockpit", c.text))
                    Actions.toast(ctx, "Copied")
                }
                setOnLongClickListener { v ->
                    // Long-press drags the clip into any app (useful in split screen); a quick long-press pins it.
                    onDragStart()
                    val data = ClipData("Cockpit", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN), ClipData.Item(c.text))
                    val started = v.startDragAndDrop(data, View.DragShadowBuilder(v), null, View.DRAG_FLAG_GLOBAL)
                    if (!started) { prefs.togglePin(c); refreshShelf() }
                    true
                }
            }, LinearLayout.LayoutParams(0, ctx.dp(52), 1f))
        }
        shots.forEach { uri ->
            shelfRow.addView(ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = Ui.lens(ctx, 12)
                clipToOutline = true
                runCatching { setImageBitmap(ctx.contentResolver.loadThumbnail(uri, android.util.Size(160, 160), null)) }
                setOnClickListener { onClose(); Actions.shareImageToClaude(ctx, uri) }
                setOnLongClickListener { v ->
                    onDragStart()
                    val data = ClipData("Screenshot", arrayOf("image/*"), ClipData.Item(uri))
                    v.startDragAndDrop(data, View.DragShadowBuilder(v), null, View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
                    true
                }
            }, LinearLayout.LayoutParams(ctx.dp(52), ctx.dp(52)))
        }
    }

    /** Screenshots from the last day (needs photo access; skipped otherwise). */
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
}
