package de.sweber.encrypted_calendar_app

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Monats-Widget: scrollbare Liste von Wochenzeilen ab der aktuellen Woche (ein halbes
 * Jahr), farbige Terminbalken wie in der App. Tippen auf einen Tag öffnet direkt den
 * Termin-Editor für dieses Datum. Kalenderauswahl je Widget über das Zahnrad.
 */
class MonthWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) update(context, manager, id)
        manager.notifyAppWidgetViewDataChanged(ids, R.id.month_list)
        DayTicker.schedule(context) // nach Mitternacht neu zeichnen
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, newOptions: Bundle) {
        update(context, manager, id)
        manager.notifyAppWidgetViewDataChanged(intArrayOf(id), R.id.month_list)
    }

    override fun onDeleted(context: Context, ids: IntArray) = WidgetPrefs.remove(context, ids)

    private val weekdayIds = intArrayOf(R.id.wd0, R.id.wd1, R.id.wd2, R.id.wd3, R.id.wd4, R.id.wd5, R.id.wd6)

    private fun update(context: Context, manager: AppWidgetManager, id: Int) {
        val snap = WidgetData.load(context)
        val today = LocalDate.now()
        val views = RemoteViews(context.packageName, R.layout.widget_month)
        // Titel = heute (ein Monatsname wäre beim Scrollen irreführend; Monatswechsel stehen fett in den Zeilen)
        views.setTextViewText(R.id.month_title,
            "${WidgetData.weekdaysShort[today.dayOfWeek.value - 1]}., ${today.dayOfMonth}. ${WidgetData.months[today.monthValue - 1]}")
        views.setInt(R.id.month_title, "setTextColor", snap.theme)
        // Wochentag von heute in der Kopfzeile in der Themafarbe
        views.setTextColor(weekdayIds[today.dayOfWeek.value - 1], snap.theme)
        val svc = Intent(context, MonthWidgetService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }
        views.setRemoteAdapter(R.id.month_list, svc)
        views.setPendingIntentTemplate(R.id.month_list, WidgetData.launchIntent(context, null, id * 16 + 1, mutable = true))
        views.setOnClickPendingIntent(R.id.month_title, WidgetData.launchIntent(context, "kalender://day?date=$today", id * 16 + 2))
        views.setOnClickPendingIntent(R.id.month_add, WidgetData.launchIntent(context, "kalender://new?date=$today", id * 16 + 3))
        views.setOnClickPendingIntent(R.id.month_settings, WidgetData.configIntent(context, id))
        manager.updateAppWidget(id, views)
    }
}

class MonthWidgetService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        MonthFactory(applicationContext, intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0))
}

private class MonthFactory(private val context: Context, private val widgetId: Int) :
    RemoteViewsService.RemoteViewsFactory {

    companion object {
        const val WEEKS = 26
        const val ROW_DP = 58f

        /** Je Wochenbild höchstens so viele Pixel (4 Byte je Pixel): größere Bilder
         *  scheitern bei der Übergabe an den Startbildschirm (Grenze ca. 1 MB). */
        const val MAX_PIXELS = 225_000f
        val dayIds = intArrayOf(R.id.d0, R.id.d1, R.id.d2, R.id.d3, R.id.d4, R.id.d5, R.id.d6)
    }

    private var snap = WidgetSnapshot(emptyList(), 0)
    private var firstWeek: LocalDate = LocalDate.now()
    private var widthPx = 600
    private var scale = 2f

    override fun onCreate() {}
    override fun onDestroy() {}

    override fun onDataSetChanged() {
        snap = WidgetData.load(context).forWidget(context, widgetId)
        val today = LocalDate.now()
        firstWeek = today.minusDays((today.dayOfWeek.value - 1).toLong())
        // Bild in voller Auflösung des Displays und in der tatsächlichen Breite
        // zeichnen – sonst wird es hochskaliert und wirkt unscharf. Hochkant gilt
        // die kleinste gemeldete Breite, quer die größte.
        val opts = AppWidgetManager.getInstance(context).getAppWidgetOptions(widgetId)
        val landscape = context.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val key = if (landscape) AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH else AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH
        val wDp = max(opts.getInt(key, 300), 160)
        scale = min(context.resources.displayMetrics.density, sqrt(MAX_PIXELS / ((wDp - 12) * ROW_DP)))
        widthPx = max(((wDp - 12) * scale).roundToInt(), 100)
    }

    override fun getCount() = WEEKS
    override fun getViewTypeCount() = 1
    override fun getItemId(position: Int) = position.toLong()
    override fun hasStableIds() = true
    override fun getLoadingView(): RemoteViews? = null

    override fun getViewAt(position: Int): RemoteViews {
        val ws = firstWeek.plusDays(position * 7L)
        return RemoteViews(context.packageName, R.layout.widget_month_week).apply {
            setImageViewBitmap(R.id.week_img,
                WeekPainter.draw(snap, ws, LocalDate.now(), widthPx, (ROW_DP * scale).roundToInt(), scale))
            for (i in 0 until 7) {
                val d = ws.plusDays(i.toLong())
                setOnClickFillInIntent(dayIds[i], Intent().setData(Uri.parse("kalender://new?date=$d")))
                setContentDescription(dayIds[i],
                    "${WidgetData.weekdays[i]}, ${d.dayOfMonth}. ${WidgetData.months[d.monthValue - 1]} – Termin anlegen")
            }
        }
    }
}

/** Zeichnet eine Wochenzeile: Tageszahlen und Terminbalken (mehrtägige durchgehend). */
object WeekPainter {
    private class Item(val ev: WidgetEvent, val c0: Int, val c1: Int, val slot: Int)

    private val sunday = Color.parseColor("#D9534F")
    private val saturday = Color.parseColor("#3F7FBF")
    private val ink = Color.parseColor("#2A2724")
    private val muted = Color.parseColor("#8C857C")
    private val line = Color.parseColor("#22000000")

    fun draw(snap: WidgetSnapshot, ws: LocalDate, today: LocalDate, w: Int, h: Int, s: Float): Bitmap {
        val bmp = Bitmap.createBitmap(max(w, 50), max(h, 30), Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val text = Paint(Paint.ANTI_ALIAS_FLAG)
        val we = ws.plusDays(6)
        val cellW = w / 7f
        val numH = 17f * s
        val slotH = 13f * s
        // kleine Toleranz: h ist auf ganze Pixel gerundet (sonst bei 2,625-facher Dichte nur 2 statt 3 Zeilen)
        val maxSlots = max(1, ((h - numH - 2 * s) / slotH + 0.05f).toInt())

        // Heute: Spalte in der Themafarbe getönt (Rahmen folgt nach den Balken)
        val todayCol = (0 until 7).firstOrNull { ws.plusDays(it.toLong()) == today } ?: -1
        val todayCell = if (todayCol >= 0)
            RectF(cellW * todayCol + 0.8f * s, 0.8f * s, cellW * (todayCol + 1) - 0.8f * s, h - 0.8f * s) else null
        if (todayCell != null) {
            p.color = (snap.theme and 0x00FFFFFF) or 0x24000000
            cv.drawRoundRect(todayCell, 5f * s, 5f * s, p)
        }

        p.color = line
        p.strokeWidth = max(1f, s * 0.5f)
        cv.drawLine(0f, 0f, w.toFloat(), 0f, p)
        val holidays = snap.events.filter { it.holiday }

        // Tageszahlen (der 1. eines Monats mit Monatsnamen – beim Scrollen die Orientierung)
        text.textAlign = Paint.Align.CENTER
        for (i in 0 until 7) {
            val d = ws.plusDays(i.toLong())
            val cx = cellW * i + cellW / 2
            val label = if (d.dayOfMonth == 1) "1. ${WidgetData.monthsShort[d.monthValue - 1]}" else "${d.dayOfMonth}"
            text.textSize = (if (d == today) 11.5f else 10.5f) * s
            text.typeface = Typeface.create(Typeface.DEFAULT,
                if (d == today || d.dayOfMonth == 1) Typeface.BOLD else Typeface.NORMAL)
            if (d == today && todayCell != null) {
                // Kopfleiste bündig im Rahmen, wie in der App
                p.color = snap.theme
                val r = 5f * s
                val bar = RectF(todayCell.left, todayCell.top, todayCell.right, 15.5f * s)
                cv.drawPath(Path().apply {
                    addRoundRect(bar, floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW)
                }, p)
                text.color = Color.WHITE
            } else {
                text.color = when {
                    i == 6 || holidays.any { it.covers(d) } -> sunday
                    i == 5 -> saturday
                    d.isBefore(today) -> muted
                    else -> ink
                }
            }
            cv.drawText(label, cx, (if (d == today) 13f else 12.5f) * s, text)
        }

        // Einträge auf Zeilen verteilen: länger laufende oben (mehrtägige nach Dauer),
        // dann Feiertage, ganztägige und zuletzt die mit Uhrzeit
        val evs = snap.events.filter { !it.end.isBefore(ws) && !it.start.isAfter(we) }
            .sortedWith(compareBy<WidgetEvent>(
                { if (it.multiDay) 0 else if (it.holiday) 1 else if (it.allDay) 2 else 3 },
                { -ChronoUnit.DAYS.between(it.start, it.end) }, { it.start }, { it.time }))
        val used = Array(7) { HashSet<Int>() }
        val items = ArrayList<Item>()
        for (e in evs) {
            val c0 = if (e.start.isBefore(ws)) 0 else ChronoUnit.DAYS.between(ws, e.start).toInt()
            val c1 = if (e.end.isAfter(we)) 6 else ChronoUnit.DAYS.between(ws, e.end).toInt()
            var slot = 0
            while ((c0..c1).any { used[it].contains(slot) }) slot++
            for (c in c0..c1) used[c].add(slot)
            items.add(Item(e, c0, c1, slot))
        }

        // Alle Zeilen zeigen Termine; was nicht passt, zählt die kleine Zahl
        // neben dem Datum. Ein Balken, der nur an einzelnen Tagen keinen Platz
        // hat, erscheint an den übrigen Tagen in einer freien Zeile.
        class Seg(val item: Item, val c0: Int, val c1: Int, val slot: Int)
        val segs = ArrayList<Seg>()
        val taken = Array(7) { HashSet<Int>() }
        val hidden = IntArray(7)
        for (item in items) if (item.slot < maxSlots) {
            for (c in item.c0..item.c1) taken[c].add(item.slot)
            segs.add(Seg(item, item.c0, item.c1, item.slot))
        }
        fun freeIn(c: Int) = (0 until maxSlots).filter { slot -> slot !in taken[c] }.toSet()
        for (item in items) if (item.slot >= maxSlots) {
            var c = item.c0
            while (c <= item.c1) {
                var free = freeIn(c)
                if (free.isEmpty()) { hidden[c]++; c++; continue }
                val from = c
                while (c < item.c1) {
                    val next = free intersect freeIn(c + 1)
                    if (next.isEmpty()) break
                    free = next
                    c++
                }
                val slot = free.min()
                for (k in from..c) taken[k].add(slot)
                segs.add(Seg(item, from, c, slot))
                c++
            }
        }

        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        text.textAlign = Paint.Align.LEFT
        text.textSize = 9.5f * s
        for (seg in segs) {
            val e = seg.item.ev
            // Balken, die in der Vor-/Folgewoche weitergehen, laufen bis an den Rand;
            // unterbrochene Balken enden eckig an der Zellgrenze.
            val contLeft = seg.c0 == seg.item.c0 && e.start.isBefore(ws)
            val contRight = seg.c1 == seg.item.c1 && e.end.isAfter(we)
            val cutLeft = seg.c0 > seg.item.c0
            val cutRight = seg.c1 < seg.item.c1
            val l = if (contLeft) 0f else seg.c0 * cellW + 1.5f * s
            val r = if (contRight) w.toFloat() else (seg.c1 + 1) * cellW - 1.5f * s
            val t = numH + seg.slot * slotH
            val rect = RectF(l, t, r, t + slotH - 1.5f * s)
            when {
                e.holiday -> { p.color = (sunday and 0x00FFFFFF) or 0x18000000; text.color = sunday }
                e.allDay || e.multiDay -> { p.color = e.color; text.color = Color.WHITE }
                else -> { p.color = (e.color and 0x00FFFFFF) or 0x2A000000; text.color = darken(e.color) }
            }
            cv.drawRoundRect(rect, 3f * s, 3f * s, p)
            if (contLeft || cutLeft) cv.drawRect(RectF(l, rect.top, l + 4f * s, rect.bottom), p)
            if (contRight || cutRight) cv.drawRect(RectF(r - 4f * s, rect.top, r, rect.bottom), p)
            cv.save()
            cv.clipRect(rect)
            cv.drawText(e.title, max(l, 0f) + 2.5f * s, t + slotH - 4.5f * s, text)
            cv.restore()
        }
        // "+N" klein rechts neben dem Datum statt in einer eigenen Zeile
        text.textAlign = Paint.Align.RIGHT
        text.textSize = 8.5f * s
        text.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        for (c in 0 until 7) {
            if (hidden[c] == 0) continue
            text.color = if (c == todayCol) Color.WHITE else muted // heute auf der Kopfleiste
            cv.drawText("+${hidden[c]}", (c + 1) * cellW - 2.5f * s, 12f * s, text)
        }
        // Rahmen um heute – über den Balken, damit er auch bei vollen Tagen auffällt
        if (todayCell != null) {
            val frame = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = 1.5f * s
                color = snap.theme
            }
            cv.drawRoundRect(todayCell, 5f * s, 5f * s, frame)
        }
        return bmp
    }

    private fun darken(c: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(c, hsv)
        hsv[2] = hsv[2] * 0.62f
        return Color.HSVToColor(hsv)
    }
}
