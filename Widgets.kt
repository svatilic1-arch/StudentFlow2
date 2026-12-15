package com.studentflow.app

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.RemoteViews
import org.json.JSONArray
import java.util.Calendar

/** Готовые цвета акцента (один источник для приложения и виджетов). */
internal val ACCENT_COLORS = intArrayOf(
    0xFF6750A4.toInt(), // фиолетовый
    0xFF1E6BD6.toInt(), // синий
    0xFF2E7D32.toInt(), // зелёный
    0xFFE65100.toInt(), // оранжевый
    0xFFC2185B.toInt(), // розовый
    0xFF00838F.toInt(), // бирюзовый
    0xFFC62828.toInt(), // красный
    0xFF3949AB.toInt(), // индиго
    0xFF827717.toInt(), // оливковый
    0xFF6D4C41.toInt(), // коричневый
    0xFF455A64.toInt(), // серо-синий
    0xFF8E24AA.toInt()  // пурпурный
)

internal data class WidgetModel(
    val label: String,
    val title: String,
    val caption: String,
    /** момент окончания для обратного отсчёта; 0 — таймера нет */
    val endAt: Long,
    val progress: Int,
    val next: String,
    val nextRefresh: Long,
    val color: Int
)

/** Читает сохранённое расписание и считает, что показывать прямо сейчас. */
internal object ScheduleData {
    private const val DAY_MS = 24L * 60 * 60 * 1000

    private fun parse(raw: String?): JSONArray? =
        if (raw == null) null else try { JSONArray(raw) } catch (_: Exception) { null }

    fun load(context: Context): WidgetModel {
        val prefs = context.getSharedPreferences("studentflow", Context.MODE_PRIVATE)
        val startStr = prefs.getString("start", "08:30") ?: "08:30"
        val duration = prefs.getInt("duration", 80).coerceIn(10, 240)
        val defaultBreak = prefs.getInt("break", 10).coerceIn(0, 120)
        val count = prefs.getInt("count", 6).coerceIn(1, 12)
        val accentIdx = prefs.getInt("accent", 0)
        val color = if (accentIdx in ACCENT_COLORS.indices) ACCENT_COLORS[accentIdx]
        else prefs.getInt("accentCustom", ACCENT_COLORS[0])
        val breaks = parse(prefs.getString("breaks", null))
        val lessons = parse(prefs.getString("lessons", null))
        val fromArr = parse(prefs.getString("dayFrom", null))
        val toArr = parse(prefs.getString("dayTo", null))

        val parts = startStr.split(":")
        val startMin = ((parts.getOrNull(0)?.toIntOrNull() ?: 8) * 60 + (parts.getOrNull(1)?.toIntOrNull() ?: 30)).coerceIn(0, 1439)

        val cal = Calendar.getInstance()
        val nowMs = cal.timeInMillis
        val msSinceMidnight =
            ((cal.get(Calendar.HOUR_OF_DAY) * 60L + cal.get(Calendar.MINUTE)) * 60 + cal.get(Calendar.SECOND)) * 1000 +
                cal.get(Calendar.MILLISECOND)
        val midnight = nowMs - msSinceMidnight
        val tomorrowRefresh = midnight + DAY_MS + 60_000L

        val day = when (cal.get(Calendar.DAY_OF_WEEK)) {
            Calendar.MONDAY -> 0
            Calendar.TUESDAY -> 1
            Calendar.WEDNESDAY -> 2
            Calendar.THURSDAY -> 3
            Calendar.FRIDAY -> 4
            Calendar.SATURDAY -> 5
            else -> -1
        }
        if (day < 0) {
            return WidgetModel("Выходной", "Сегодня пар нет", "Отдыхайте", 0, 0, "", tomorrowRefresh, color)
        }

        // с какой по какую пару учимся в этот день
        val first = ((fromArr?.optInt(day, 1) ?: 1) - 1).coerceIn(0, count - 1)
        val last = (minOf(toArr?.optInt(day, 12) ?: 12, count) - 1).coerceIn(first, count - 1)

        val starts = LongArray(count)
        val ends = LongArray(count)
        var from = startMin
        for (i in 0 until count) {
            starts[i] = midnight + from * 60_000L
            ends[i] = starts[i] + duration * 60_000L
            from += duration + (breaks?.optInt(i, defaultBreak) ?: defaultBreak)
        }

        fun name(i: Int): String {
            val o = lessons?.optJSONObject(day * 12 + i)
            val s = o?.optString("s", "") ?: ""
            return if (s.isBlank() || s == "Пара ${i + 1}") "${i + 1}-я пара" else s
        }

        fun room(i: Int): String {
            val r = lessons?.optJSONObject(day * 12 + i)?.optString("r", "") ?: ""
            return if (r.isBlank()) "" else " · ауд. $r"
        }

        fun hhmm(ms: Long): String {
            val c = Calendar.getInstance()
            c.timeInMillis = ms
            return String.format(java.util.Locale.US, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
        }

        fun nextText(i: Int): String =
            if (i < last) "Дальше: ${name(i + 1)} · ${hhmm(starts[i + 1])}" else "Это последняя пара"

        if (nowMs < starts[first]) {
            val label = if (first > 0) "Сегодня к ${first + 1}-й паре" else "Начало занятий"
            return WidgetModel(label, name(first), "до начала ${first + 1}-й пары", starts[first], 0, "", starts[first], color)
        }
        for (i in first..last) {
            if (nowMs >= starts[i] && nowMs < ends[i]) {
                val progress = ((nowMs - starts[i]) * 100 / (ends[i] - starts[i])).toInt().coerceIn(0, 100)
                return WidgetModel("Урок ${i + 1}${room(i)}", name(i), "до конца пары", ends[i], progress, nextText(i), ends[i], color)
            }
            if (i < last && nowMs >= ends[i] && nowMs < starts[i + 1]) {
                val progress = ((nowMs - ends[i]) * 100 / (starts[i + 1] - ends[i])).toInt().coerceIn(0, 100)
                return WidgetModel(
                    "Перемена", name(i + 1), "до начала ${i + 2}-й пары", starts[i + 1], progress,
                    "Дальше: ${name(i + 1)} · ${hhmm(starts[i + 1])}", starts[i + 1], color
                )
            }
        }
        return WidgetModel("Завершено", "Уроки закончились", "На сегодня всё", 0, 100, "", tomorrowRefresh, color)
    }
}

internal object WidgetUpdater {
    fun updateAll(context: Context) {
        val app = context.applicationContext
        val mgr = AppWidgetManager.getInstance(app)
        val compactIds = mgr.getAppWidgetIds(ComponentName(app, CompactWidget::class.java))
        val mediumIds = mgr.getAppWidgetIds(ComponentName(app, MediumWidget::class.java))
        val notifyOn = app.getSharedPreferences("studentflow", Context.MODE_PRIVATE).getBoolean("notify", false)
        if (compactIds.isEmpty() && mediumIds.isEmpty() && !notifyOn) {
            LessonNotification.cancel(app)
            return
        }

        val model = ScheduleData.load(app)
        if (compactIds.isNotEmpty()) mgr.updateAppWidget(compactIds, build(app, model, R.layout.widget_compact, false))
        if (mediumIds.isNotEmpty()) mgr.updateAppWidget(mediumIds, build(app, model, R.layout.widget_medium, true))
        if (notifyOn) LessonNotification.show(app, model) else LessonNotification.cancel(app)
        scheduleNext(app, model.nextRefresh)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun build(context: Context, m: WidgetModel, layout: Int, medium: Boolean): RemoteViews {
        val v = RemoteViews(context.packageName, layout)
        v.setInt(R.id.bg, "setColorFilter", m.color)
        v.setTextViewText(R.id.label, m.label)
        v.setTextViewText(R.id.title, m.title)

        val now = System.currentTimeMillis()
        if (m.endAt > 0L && Build.VERSION.SDK_INT >= 24) {
            v.setViewVisibility(R.id.timer, View.VISIBLE)
            v.setChronometerCountDown(R.id.timer, true)
            v.setChronometer(R.id.timer, SystemClock.elapsedRealtime() + (m.endAt - now), null, true)
            v.setTextViewText(R.id.caption, m.caption)
        } else if (m.endAt > 0L) {
            v.setViewVisibility(R.id.timer, View.GONE)
            val minutes = ((m.endAt - now) / 60_000L).coerceAtLeast(0)
            v.setTextViewText(R.id.caption, "${m.caption}: $minutes мин")
        } else {
            v.setViewVisibility(R.id.timer, View.GONE)
            v.setTextViewText(R.id.caption, m.caption)
        }

        if (medium) {
            v.setProgressBar(R.id.progress, 100, m.progress, false)
            v.setTextViewText(R.id.next, m.next)
        }
        v.setOnClickPendingIntent(R.id.root, openApp(context))
        return v
    }

    /** Следующее обновление: на границе пары/перемены, но не реже раза в 5 минут. */
    private fun scheduleNext(context: Context, boundary: Long) {
        val now = System.currentTimeMillis()
        val at = minOf(boundary, now + 5 * 60_000L).coerceAtLeast(now + 15_000L)
        val am = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = PendingIntent.getBroadcast(
            context, 1, Intent(context, WidgetRefreshReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.set(AlarmManager.RTC_WAKEUP, at, pi)
    }

    /** Просит систему добавить виджет на рабочий стол (Android 8+). */
    fun pin(context: Context, cls: Class<*>): Boolean {
        if (Build.VERSION.SDK_INT < 26) return false
        val mgr = AppWidgetManager.getInstance(context)
        if (!mgr.isRequestPinAppWidgetSupported) return false
        return mgr.requestPinAppWidget(ComponentName(context, cls), null, null)
    }
}

/** Закреплённое уведомление с текущей парой — видно и на экране блокировки. */
internal object LessonNotification {
    private const val CHANNEL = "lesson_now"
    private const val ID = 4201

    private fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun cancel(context: Context) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.cancel(ID)
    }

    fun show(context: Context, m: WidgetModel) {
        // нет пары/перемены с отсчётом — убираем уведомление, чтобы не мозолило глаза
        if (m.endAt <= 0L || !allowed(context)) {
            cancel(context)
            return
        }
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder: Notification.Builder
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Текущая пара", NotificationManager.IMPORTANCE_LOW)
            channel.lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            channel.setShowBadge(false)
            nm.createNotificationChannel(channel)
            builder = Notification.Builder(context, CHANNEL)
        } else {
            builder = Notification.Builder(context)
        }
        val open = PendingIntent.getActivity(
            context, 2, Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder
            .setSmallIcon(R.drawable.ic_stat_lesson)
            .setContentTitle(m.title)
            .setContentText("${m.label} · ${m.caption}")
            .setColor(m.color)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(open)
        if (Build.VERSION.SDK_INT >= 24) {
            builder.setWhen(m.endAt).setShowWhen(true).setUsesChronometer(true).setChronometerCountDown(true)
        }
        nm.notify(ID, builder.build())
    }
}

class CompactWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.updateAll(context)
    }

    override fun onEnabled(context: Context) {
        WidgetUpdater.updateAll(context)
    }
}

class MediumWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        WidgetUpdater.updateAll(context)
    }

    override fun onEnabled(context: Context) {
        WidgetUpdater.updateAll(context)
    }
}

class WidgetRefreshReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        WidgetUpdater.updateAll(context)
    }
}
