package com.studentflow.app

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

private val shortDays = listOf("Пн", "Вт", "Ср", "Чт", "Пт", "Сб")
private val fullDays = listOf("Понедельник", "Вторник", "Среда", "Четверг", "Пятница", "Суббота")

private class Accent(val name: String, val color: Color)

private val accentNames = listOf(
    "Фиолетовый", "Синий", "Зелёный", "Оранжевый", "Розовый", "Бирюзовый",
    "Красный", "Индиго", "Оливковый", "Коричневый", "Серо-синий", "Пурпурный"
)

private val accents = ACCENT_COLORS.mapIndexed { i, c -> Accent(accentNames[i], Color(c)) }

private const val DAYS = 6
private const val MAX_LESSONS = 12

private data class Lesson(val subject: String = "", val room: String = "", val teacher: String = "")

private enum class Kind(val title: String, val single: String) {
    SUBJECTS("Предметы", "предмет"),
    TEACHERS("Преподаватели", "преподавателя"),
    ROOMS("Кабинеты", "кабинет")
}

/** Всё состояние приложения; сохраняется в SharedPreferences на устройстве. */
private class ScheduleState(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("studentflow", Context.MODE_PRIVATE)

    var start by mutableStateOf(prefs.getString("start", "08:30") ?: "08:30")
    var duration by mutableIntStateOf(prefs.getInt("duration", 80).coerceIn(10, 240))
    var defaultBreak by mutableIntStateOf(prefs.getInt("break", 10).coerceIn(0, 120))
    var count by mutableIntStateOf(prefs.getInt("count", 6).coerceIn(1, MAX_LESSONS))
    var group by mutableStateOf(prefs.getString("group", "Моя группа") ?: "Моя группа")
    /** индекс готового цвета; accents.size — свой цвет (customColor) */
    var accent by mutableIntStateOf(prefs.getInt("accent", 0).coerceIn(0, accents.size))
    var customColor by mutableIntStateOf(prefs.getInt("accentCustom", ACCENT_COLORS[0]))
    /** 0 системная, 1 светлая, 2 тёмная, 3 чёрная (AMOLED) */
    var themeMode by mutableIntStateOf(prefs.getInt("theme", 0).coerceIn(0, 3))
    var notify by mutableStateOf(prefs.getBoolean("notify", false))
    var textScale by mutableIntStateOf(prefs.getInt("textScale", 1).coerceIn(0, 2))

    /** breaks[i] — перемена после (i+1)-й пары */
    val breaks = mutableStateListOf<Int>()
    /** с какой / по какую пару учимся в каждый день (1-based) */
    val dayFrom = mutableStateListOf<Int>()
    val dayTo = mutableStateListOf<Int>()
    val lessons: List<SnapshotStateList<Lesson>> = List(DAYS) { mutableStateListOf<Lesson>() }
    val subjects = mutableStateListOf<String>()
    val teachers = mutableStateListOf<String>()
    val rooms = mutableStateListOf<String>()

    init {
        val bArr = parseArray(prefs.getString("breaks", null))
        for (i in 0 until MAX_LESSONS - 1) breaks.add((bArr?.optInt(i, defaultBreak) ?: defaultBreak).coerceIn(0, 120))

        val fromArr = parseArray(prefs.getString("dayFrom", null))
        val toArr = parseArray(prefs.getString("dayTo", null))
        for (d in 0 until DAYS) {
            dayFrom.add((fromArr?.optInt(d, 1) ?: 1).coerceIn(1, MAX_LESSONS))
            dayTo.add((toArr?.optInt(d, MAX_LESSONS) ?: MAX_LESSONS).coerceIn(1, MAX_LESSONS))
        }

        val arr = parseArray(prefs.getString("lessons", null))
        for (d in 0 until DAYS) for (i in 0 until MAX_LESSONS) {
            val o = arr?.optJSONObject(d * MAX_LESSONS + i)
            val s = o?.optString("s", "") ?: ""
            lessons[d].add(
                Lesson(
                    subject = if (s == "Пара ${i + 1}") "" else s,
                    room = o?.optString("r", "") ?: "",
                    teacher = o?.optString("t", "") ?: ""
                )
            )
        }
        loadList("subjects", subjects) { it.subject }
        loadList("teachers", teachers) { it.teacher }
        loadList("rooms", rooms) { it.room }
    }

    private fun parseArray(raw: String?): JSONArray? =
        if (raw == null) null else try { JSONArray(raw) } catch (_: Exception) { null }

    private fun loadList(key: String, target: SnapshotStateList<String>, pick: (Lesson) -> String) {
        val arr = parseArray(prefs.getString(key, null))
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val v = arr.optString(i, "")
                if (v.isNotBlank()) target.add(v)
            }
        } else {
            lessons.flatten().map(pick).filter { it.isNotBlank() }.distinct().forEach { target.add(it) }
        }
    }

    fun list(kind: Kind): SnapshotStateList<String> = when (kind) {
        Kind.SUBJECTS -> subjects
        Kind.TEACHERS -> teachers
        Kind.ROOMS -> rooms
    }

    fun save() {
        val data = JSONArray()
        for (d in 0 until DAYS) for (i in 0 until MAX_LESSONS) {
            val l = lessons[d][i]
            data.put(JSONObject().put("s", l.subject).put("r", l.room).put("t", l.teacher))
        }
        prefs.edit()
            .putString("start", start)
            .putInt("duration", duration)
            .putInt("break", defaultBreak)
            .putInt("count", count)
            .putString("group", group)
            .putInt("accent", accent)
            .putInt("accentCustom", customColor)
            .putBoolean("notify", notify)
            .putString("dayFrom", JSONArray(dayFrom.toList()).toString())
            .putString("dayTo", JSONArray(dayTo.toList()).toString())
            .putInt("theme", themeMode)
            .putInt("textScale", textScale)
            .putString("breaks", JSONArray(breaks.toList()).toString())
            .putString("lessons", data.toString())
            .putString("subjects", JSONArray(subjects.toList()).toString())
            .putString("teachers", JSONArray(teachers.toList()).toString())
            .putString("rooms", JSONArray(rooms.toList()).toString())
            .apply()
        try { WidgetUpdater.updateAll(appContext) } catch (_: Exception) { }
    }

    fun setAllBreaks(minutes: Int) {
        defaultBreak = minutes
        for (i in breaks.indices) breaks[i] = minutes
        save()
    }

    fun setLesson(day: Int, index: Int, lesson: Lesson) {
        val clean = Lesson(lesson.subject.trim(), lesson.room.trim(), lesson.teacher.trim())
        lessons[day][index] = clean
        addUnique(subjects, clean.subject)
        addUnique(teachers, clean.teacher)
        addUnique(rooms, clean.room)
        save()
    }

    private fun addUnique(list: SnapshotStateList<String>, value: String) {
        if (value.isNotBlank() && list.none { it.equals(value, ignoreCase = true) }) list.add(value)
    }

    fun addEntry(kind: Kind, value: String) {
        addUnique(list(kind), value.trim())
        save()
    }

    /** Переименование справочника с заменой во всех парах расписания. */
    fun renameEntry(kind: Kind, old: String, new: String) {
        val v = new.trim()
        if (v.isBlank() || v == old) return
        val list = list(kind)
        val idx = list.indexOf(old)
        if (idx >= 0) {
            if (list.any { it == v }) list.removeAt(idx) else list[idx] = v
        }
        for (d in 0 until DAYS) for (i in 0 until MAX_LESSONS) {
            val l = lessons[d][i]
            lessons[d][i] = when (kind) {
                Kind.SUBJECTS -> if (l.subject == old) l.copy(subject = v) else l
                Kind.TEACHERS -> if (l.teacher == old) l.copy(teacher = v) else l
                Kind.ROOMS -> if (l.room == old) l.copy(room = v) else l
            }
        }
        save()
    }

    fun removeEntry(kind: Kind, value: String) {
        list(kind).remove(value)
        save()
    }

    private fun startMinutes(): Int {
        val p = start.split(":")
        val h = p.getOrNull(0)?.toIntOrNull() ?: 8
        val m = p.getOrNull(1)?.toIntOrNull() ?: 30
        return (h * 60 + m).coerceIn(0, 1439)
    }

    /** Начало и конец пары в минутах от полуночи. */
    fun range(index: Int): Pair<Int, Int> {
        var from = startMinutes()
        for (j in 0 until index) from += duration + breaks.getOrElse(j) { defaultBreak }
        return from to from + duration
    }

    fun times(index: Int): Pair<String, String> = range(index).let { fmt(it.first) to fmt(it.second) }

    fun copyDay(from: Int, targets: List<Int>) {
        for (d in targets) if (d != from) {
            for (i in 0 until MAX_LESSONS) lessons[d][i] = lessons[from][i]
            dayFrom[d] = dayFrom[from]
            dayTo[d] = dayTo[from]
        }
        save()
    }

    /** Индекс первой пары дня (0-based). */
    fun firstOf(day: Int): Int = (dayFrom[day] - 1).coerceIn(0, count - 1)

    /** Индекс последней пары дня (0-based). */
    fun lastOf(day: Int): Int = (minOf(dayTo[day], count) - 1).coerceIn(firstOf(day), count - 1)

    fun accentColor(): Color = if (accent < accents.size) accents[accent].color else Color(customColor)

    private fun fmt(m: Int) = String.format(Locale.US, "%02d:%02d", (m / 60) % 24, m % 60)

    fun startHourMinute(): Pair<Int, Int> = startMinutes().let { it / 60 to it % 60 }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { StudentFlowApp(applicationContext) }
    }
}

/** Индекс сегодняшнего дня (0 = Пн ... 5 = Сб); null в воскресенье. */
private fun realToday(): Int? = when (Calendar.getInstance().get(Calendar.DAY_OF_WEEK)) {
    Calendar.MONDAY -> 0
    Calendar.TUESDAY -> 1
    Calendar.WEDNESDAY -> 2
    Calendar.THURSDAY -> 3
    Calendar.FRIDAY -> 4
    Calendar.SATURDAY -> 5
    else -> null
}

private fun todayIndex(): Int = realToday() ?: 0

private fun nowMinutes(): Int = Calendar.getInstance().let { it.get(Calendar.HOUR_OF_DAY) * 60 + it.get(Calendar.MINUTE) }

@Composable
private fun StudentFlowApp(context: Context) {
    val state = remember { ScheduleState(context) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var selectedDay by rememberSaveable { mutableIntStateOf(todayIndex()) }
    var editing by rememberSaveable { mutableIntStateOf(-1) }

    val dark = when (state.themeMode) {
        1 -> false
        2, 3 -> true
        else -> isSystemInDarkTheme()
    }
    val amoled = state.themeMode == 3
    val accent = state.accentColor()
    val scheme = if (dark) {
        darkColorScheme(
            primary = lerp(accent, Color.White, 0.35f),
            onPrimary = Color(0xFF1D1B20),
            primaryContainer = lerp(accent, Color.Black, 0.45f),
            onPrimaryContainer = Color.White,
            background = if (amoled) Color.Black else Color(0xFF141218),
            surface = if (amoled) Color(0xFF0F0F11) else Color(0xFF211F26),
            onBackground = Color(0xFFE6E0E9),
            onSurface = Color(0xFFE6E0E9)
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            primaryContainer = lerp(accent, Color.White, 0.85f),
            onPrimaryContainer = Color(0xFF24212B),
            background = Color(0xFFF7F5FC),
            surface = Color.White,
            onBackground = Color(0xFF24212B),
            onSurface = Color(0xFF24212B)
        )
    }

    val view = LocalView.current
    SideEffect {
        val window = (view.context as? Activity)?.window
        if (window != null) {
            window.statusBarColor = scheme.background.toArgb()
            window.navigationBarColor = scheme.background.toArgb()
            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = !dark
            controller.isAppearanceLightNavigationBars = !dark
        }
    }

    val baseDensity = LocalDensity.current
    val factor = listOf(0.9f, 1f, 1.15f)[state.textScale]
    CompositionLocalProvider(LocalDensity provides Density(baseDensity.density, baseDensity.fontScale * factor)) {
        MaterialTheme(colorScheme = scheme) {
            Scaffold(containerColor = MaterialTheme.colorScheme.background, bottomBar = {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                    NavigationBarItem(selected = tab == 0, onClick = { tab = 0 }, icon = { Icon(Icons.Default.CalendarMonth, null) }, label = { Text("Расписание") })
                    NavigationBarItem(selected = tab == 1, onClick = { tab = 1 }, icon = { Icon(Icons.Default.Book, null) }, label = { Text("Справочник") })
                    NavigationBarItem(selected = tab == 2, onClick = { tab = 2 }, icon = { Icon(Icons.Default.Settings, null) }, label = { Text("Настройки") })
                }
            }) { padding ->
                when (tab) {
                    0 -> ScheduleScreen(state, selectedDay, { selectedDay = it }, { editing = it }, Modifier.padding(padding))
                    1 -> DirectoryScreen(state, Modifier.padding(padding))
                    else -> SettingsScreen(state, Modifier.padding(padding)) { tab = 0 }
                }
            }
            if (editing in 0 until MAX_LESSONS) {
                LessonDialog(state, selectedDay, editing) { editing = -1 }
            }
        }
    }
}

@Composable
private fun ScheduleScreen(
    state: ScheduleState,
    selectedDay: Int,
    onDay: (Int) -> Unit,
    onEdit: (Int) -> Unit,
    modifier: Modifier
) {
    var now by remember { mutableIntStateOf(nowMinutes()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000)
            now = nowMinutes()
        }
    }
    var copyDialog by remember { mutableStateOf(false) }
    var rangeDialog by remember { mutableStateOf(false) }
    val first = state.firstOf(selectedDay)
    val last = state.lastOf(selectedDay)
    val isToday = realToday() == selectedDay
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.onSurfaceVariant

    Column(modifier.fillMaxSize().padding(horizontal = 18.dp)) {
        Spacer(Modifier.height(18.dp))
        Text("STUDENTFLOW", color = primary, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
        Text("Моё расписание", fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(state.group, color = muted, modifier = Modifier.padding(top = 3.dp))
        Spacer(Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            shortDays.forEachIndexed { index, day ->
                val active = selectedDay == index
                Surface(
                    modifier = Modifier.weight(1f).clickable { onDay(index) },
                    shape = RoundedCornerShape(14.dp),
                    color = if (active) primary else MaterialTheme.colorScheme.surface
                ) {
                    Box(Modifier.padding(vertical = 14.dp), contentAlignment = Alignment.Center) {
                        Text(
                            day,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (isToday) "${fullDays[selectedDay]} · сегодня" else fullDays[selectedDay],
                fontSize = 19.sp, fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.weight(1f))
            Text("${last - first + 1} пар · ${state.duration} мин", color = primary, fontSize = 12.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            TextButton(onClick = { rangeDialog = true }, contentPadding = PaddingValues(0.dp)) {
                Text("Пары дня: с ${first + 1} по ${last + 1}", fontSize = 13.sp)
            }
            TextButton(onClick = { copyDialog = true }, contentPadding = PaddingValues(0.dp)) {
                Text("Копировать день", fontSize = 13.sp)
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
            items((first..last).toList()) { i ->
                val times = state.times(i)
                val range = state.range(i)
                val current = isToday && now >= range.first && now < range.second
                val l = state.lessons[selectedDay][i]
                Surface(
                    shape = RoundedCornerShape(18.dp),
                    color = if (current) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                    shadowElevation = 1.dp
                ) {
                    Row(
                        Modifier.fillMaxWidth().clickable { onEdit(i) }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.width(76.dp)) {
                            Text(times.first, color = primary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Text(times.second, color = muted, fontSize = 12.sp)
                        }
                        Box(Modifier.width(3.dp).height(48.dp).background(primary.copy(alpha = .35f), RoundedCornerShape(4.dp)))
                        Column(Modifier.weight(1f).padding(start = 12.dp)) {
                            if (current) Text("Идёт сейчас", color = primary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            if (l.subject.isBlank()) {
                                Text("${i + 1}-я пара", color = muted, fontSize = 15.sp)
                            } else {
                                Text(l.subject, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                            }
                            val details = listOfNotNull(
                                l.room.takeIf { it.isNotBlank() }?.let { "Ауд. $it" },
                                l.teacher.takeIf { it.isNotBlank() }
                            ).joinToString(" · ")
                            Text(details.ifBlank { "Нажмите, чтобы заполнить" }, color = muted, fontSize = 12.sp)
                        }
                        Icon(Icons.Default.Edit, contentDescription = "Изменить", tint = MaterialTheme.colorScheme.outline)
                    }
                }
            }
        }
    }

    if (rangeDialog) {
        RangeDialog(state, selectedDay) { rangeDialog = false }
    }

    if (copyDialog) {
        val chosen = remember { mutableStateListOf<Int>() }
        AlertDialog(
            onDismissRequest = { copyDialog = false },
            title = { Text("Копировать «${fullDays[selectedDay]}» на:") },
            text = {
                Column {
                    for (d in 0 until DAYS) {
                        if (d == selectedDay) continue
                        Row(
                            Modifier.fillMaxWidth().clickable { if (d in chosen) chosen.remove(d) else chosen.add(d) },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = d in chosen, onCheckedChange = { if (it) chosen.add(d) else chosen.remove(d) })
                            Text(fullDays[d])
                        }
                    }
                    Text("Пары выбранных дней будут заменены.", color = muted, fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(enabled = chosen.isNotEmpty(), onClick = {
                    state.copyDay(selectedDay, chosen.toList())
                    copyDialog = false
                }) { Text("Копировать") }
            },
            dismissButton = { TextButton(onClick = { copyDialog = false }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun SettingsScreen(state: ScheduleState, modifier: Modifier, onDone: () -> Unit) {
    val ctx = LocalContext.current
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = PaddingValues(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Text("Настройки", fontSize = 28.sp, fontWeight = FontWeight.Bold) }
        item { SettingCard("Учебная неделя", "6 дней · понедельник — суббота") }
        item {
            SettingCard("Название группы", "") {
                OutlinedTextField(
                    state.group, { state.group = it; state.save() },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    placeholder = { Text("Например, 26ЭС(2)") }
                )
            }
        }
        item {
            SettingCard("Начало первой пары", "Время начала занятий") {
                OutlinedButton(
                    onClick = {
                        val (h, m) = state.startHourMinute()
                        TimePickerDialog(ctx, { _, hh, mm ->
                            state.start = String.format(Locale.US, "%02d:%02d", hh, mm)
                            state.save()
                        }, h, m, true).show()
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text(state.start, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
            }
        }
        item {
            SettingCard("Длительность пары", "По умолчанию 80 минут, для всех шести дней") {
                IntField(state.duration, "Минуты", 10, 240) { state.duration = it; state.save() }
                Text("Сейчас: ${state.duration / 60} ч ${state.duration % 60} мин", color = MaterialTheme.colorScheme.primary, fontSize = 13.sp)
            }
        }
        item {
            SettingCard("Количество пар в день", "От 1 до $MAX_LESSONS") {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    OutlinedButton(onClick = { state.count = (state.count - 1).coerceIn(1, MAX_LESSONS); state.save() }) { Text("−") }
                    Text("${state.count}", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    OutlinedButton(onClick = { state.count = (state.count + 1).coerceIn(1, MAX_LESSONS); state.save() }) { Text("+") }
                }
            }
        }
        item {
            SettingCard("Перемены", "Общая перемена применяется ко всем промежуткам между парами") {
                IntField(state.defaultBreak, "Общая перемена, минуты", 0, 120) { state.setAllBreaks(it) }
            }
        }
        if (state.count > 1) {
            item {
                SettingCard("Перемены по отдельности", "Например, большая перемена после 2-й пары") {
                    for (i in 0 until state.count - 1) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("После ${i + 1}-й пары", Modifier.weight(1f))
                            IntField(state.breaks[i], "мин", 0, 120, Modifier.width(110.dp), showHint = false) {
                                state.breaks[i] = it; state.save()
                            }
                        }
                    }
                }
            }
        }
        item {
            SettingCard("Оформление", "Тема, цвет и размер текста") {
                Text("Тема", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChoiceRow(listOf("Система", "Светлая", "Тёмная", "Чёрная"), state.themeMode) { state.themeMode = it; state.save() }
                Text("Цвет акцента", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                accents.chunked(6).forEachIndexed { row, group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        group.forEachIndexed { k, a ->
                            val i = row * 6 + k
                            Box(
                                Modifier.size(38.dp).background(a.color, CircleShape).clickable { state.accent = i; state.save() },
                                contentAlignment = Alignment.Center
                            ) {
                                if (state.accent == i) Icon(Icons.Default.Check, a.name, tint = Color.White, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
                var hex by remember { mutableStateOf(String.format("%06X", state.customColor and 0xFFFFFF)) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(
                        Modifier.size(38.dp).background(Color(state.customColor), CircleShape).clickable { state.accent = accents.size; state.save() },
                        contentAlignment = Alignment.Center
                    ) {
                        if (state.accent == accents.size) Icon(Icons.Default.Check, "Свой цвет", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                    OutlinedTextField(
                        value = hex,
                        onValueChange = { v ->
                            val c = v.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                            hex = c
                            if (c.length == 6) {
                                state.customColor = (0xFF000000L or c.toLong(16)).toInt()
                                state.accent = accents.size
                                state.save()
                            }
                        },
                        label = { Text("Свой цвет, HEX") },
                        prefix = { Text("#") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                }
                Text("Размер текста", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                ChoiceRow(listOf("Мелкий", "Обычный", "Крупный"), state.textScale) { state.textScale = it; state.save() }
            }
        }
        item {
            SettingCard("Виджеты", "Текущая пара и обратный отсчёт на рабочем столе") {
                val addWidget = { cls: Class<*> ->
                    if (!WidgetUpdater.pin(ctx, cls)) {
                        Toast.makeText(ctx, "Долгое нажатие на рабочем столе → Виджеты → StudentFlow", Toast.LENGTH_LONG).show()
                    }
                }
                OutlinedButton(onClick = { addWidget(CompactWidget::class.java) }, modifier = Modifier.fillMaxWidth()) { Text("Добавить виджет 2×2") }
                OutlinedButton(onClick = { addWidget(MediumWidget::class.java) }, modifier = Modifier.fillMaxWidth()) { Text("Добавить виджет 4×2") }
                Text(
                    "Цвет виджетов берётся из выбранного акцента.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
            }
        }
        item {
            val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                state.notify = granted
                state.save()
            }
            SettingCard("Экран блокировки", "Закреплённое уведомление с текущей парой и отсчётом") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Показывать текущую пару", Modifier.weight(1f))
                    Switch(checked = state.notify, onCheckedChange = { on ->
                        if (!on) {
                            state.notify = false
                            state.save()
                        } else if (Build.VERSION.SDK_INT >= 33) {
                            permLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        } else {
                            state.notify = true
                            state.save()
                        }
                    })
                }
                Text(
                    "Уведомление видно на заблокированном экране. Виджеты на экран блокировки добавляются средствами телефона, если он это поддерживает (долгое нажатие на экране блокировки).",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
            }
        }
        item {
            Button(onClick = { state.save(); onDone() }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.Check, null); Spacer(Modifier.width(8.dp)); Text("Готово")
            }
        }
        item {
            SettingCard("О приложении", "StudentFlow · версия 1.0") {
                Text("Автор: kon", fontWeight = FontWeight.SemiBold)
                Text(
                    "Расписание на шесть учебных дней. Все данные хранятся только на этом устройстве.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
            }
        }
    }
}

@Composable
private fun DirectoryScreen(state: ScheduleState, modifier: Modifier) {
    // kind + старое значение (null — добавление)
    var dialog by remember { mutableStateOf<Pair<Kind, String?>?>(null) }
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 18.dp),
        contentPadding = PaddingValues(vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item { Text("Справочник", fontSize = 28.sp, fontWeight = FontWeight.Bold) }
        item { Text("Предметы, преподаватели и кабинеты. Переименование меняет запись во всём расписании.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp) }
        for (kind in Kind.values()) {
            item {
                val list = state.list(kind)
                SettingCard(kind.title, "") {
                    if (list.isEmpty()) Text("Пока пусто", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
                    list.toList().forEach { value ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(value, Modifier.weight(1f))
                            IconButton(onClick = { dialog = kind to value }) { Icon(Icons.Default.Edit, "Изменить", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            IconButton(onClick = { state.removeEntry(kind, value) }) { Icon(Icons.Default.Delete, "Удалить", tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                    }
                    OutlinedButton(onClick = { dialog = kind to null }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Add, null); Spacer(Modifier.width(8.dp)); Text("Добавить ${kind.single}")
                    }
                }
            }
        }
    }
    dialog?.let { (kind, old) ->
        var text by remember(kind, old) { mutableStateOf(old ?: "") }
        AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(if (old == null) "Добавить ${kind.single}" else "Изменить") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = {
                    if (old == null) state.addEntry(kind, text) else state.renameEntry(kind, old, text)
                    dialog = null
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Отмена") } }
        )
    }
}

@Composable
private fun LessonDialog(state: ScheduleState, day: Int, idx: Int, onClose: () -> Unit) {
    val current = state.lessons[day][idx]
    var subject by remember(day, idx) { mutableStateOf(current.subject) }
    var room by remember(day, idx) { mutableStateOf(current.room) }
    var teacher by remember(day, idx) { mutableStateOf(current.teacher) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("${idx + 1}-я пара · ${fullDays[day]}") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SuggestField(subject, "Предмет", state.subjects) { subject = it }
                SuggestField(teacher, "Преподаватель", state.teachers) { teacher = it }
                SuggestField(room, "Кабинет", state.rooms) { room = it }
            }
        },
        confirmButton = {
            TextButton(onClick = { state.setLesson(day, idx, Lesson(subject, room, teacher)); onClose() }) { Text("Сохранить") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { state.setLesson(day, idx, Lesson()); onClose() }) { Text("Очистить") }
                TextButton(onClick = onClose) { Text("Отмена") }
            }
        }
    )
}

@Composable
private fun SuggestField(value: String, label: String, options: List<String>, onValue: (String) -> Unit) {
    Column {
        OutlinedTextField(value, onValue, label = { Text(label) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (options.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
                items(options.toList()) { o ->
                    SuggestionChip(onClick = { onValue(o) }, label = { Text(o) })
                }
            }
        }
    }
}

@Composable
private fun RangeDialog(state: ScheduleState, day: Int, onClose: () -> Unit) {
    var from by remember { mutableIntStateOf(state.firstOf(day) + 1) }
    var to by remember { mutableIntStateOf(state.lastOf(day) + 1) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("Пары: ${fullDays[day]}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(
                    "С какой по какую пару вы учитесь в этот день. Время пар не сдвигается: если начать со 2-й, первая просто скрывается.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp
                )
                Stepper("Первая пара", from) { from = it.coerceIn(1, to) }
                Stepper("Последняя пара", to) { to = it.coerceIn(from, state.count) }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                state.dayFrom[day] = from
                state.dayTo[day] = to
                state.save()
                onClose()
            }) { Text("Сохранить") }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    state.dayFrom[day] = 1
                    state.dayTo[day] = MAX_LESSONS
                    state.save()
                    onClose()
                }) { Text("Все пары") }
                TextButton(onClick = onClose) { Text("Отмена") }
            }
        }
    )
}

@Composable
private fun Stepper(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(label, Modifier.weight(1f))
        OutlinedButton(onClick = { onChange(value - 1) }) { Text("−") }
        Text("$value", fontSize = 18.sp, fontWeight = FontWeight.Bold)
        OutlinedButton(onClick = { onChange(value + 1) }) { Text("+") }
    }
}

@Composable
private fun ChoiceRow(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, label ->
            val active = i == selected
            Surface(
                modifier = Modifier.weight(1f).clickable { onSelect(i) },
                shape = RoundedCornerShape(12.dp),
                color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant
            ) {
                Box(Modifier.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                    Text(
                        label, fontSize = 13.sp,
                        color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun SettingCard(title: String, subtitle: String, content: @Composable ColumnScope.() -> Unit = {}) {
    Surface(shape = RoundedCornerShape(18.dp), color = MaterialTheme.colorScheme.surface, shadowElevation = 1.dp, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
            if (subtitle.isNotBlank()) Text(subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
            content()
        }
    }
}

/** Числовое поле: можно свободно стирать и вводить; значение применяется, когда оно в допустимом диапазоне. */
@Composable
private fun IntField(
    value: Int,
    label: String,
    min: Int,
    max: Int,
    modifier: Modifier = Modifier.fillMaxWidth(),
    showHint: Boolean = true,
    onValue: (Int) -> Unit
) {
    var text by remember(value) { mutableStateOf(value.toString()) }
    val parsed = text.toIntOrNull()
    OutlinedTextField(
        value = text,
        onValueChange = { s ->
            val clean = s.filter { it.isDigit() }.take(3)
            text = clean
            clean.toIntOrNull()?.let { if (it in min..max) onValue(it) }
        },
        label = { Text(label) },
        supportingText = if (showHint) ({ Text("от $min до $max") }) else null,
        isError = parsed == null || parsed !in min..max,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        singleLine = true,
        modifier = modifier
    )
}
