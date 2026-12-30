package com.yotam.timehelper

import android.content.BroadcastReceiver
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

class MainActivity : ComponentActivity() {

    private lateinit var store: ScheduleStore
    private lateinit var driveSync: DriveSync
    private lateinit var driveAuth: DriveAuth

    private var selectedDay by mutableStateOf(LocalDate.now())
    private var calendarMonth by mutableStateOf(YearMonth.now())
    private var monthEvents by mutableStateOf<Map<LocalDate, List<Event>>>(emptyMap())
    private var weekEvents by mutableStateOf<Map<LocalDate, List<Event>>>(emptyMap())
    private var weekMode by mutableStateOf(false)
    private var dayEvents by mutableStateOf<List<Event>>(emptyList())
    private var upcoming by mutableStateOf<List<Event>>(emptyList())
    private var courses by mutableStateOf<List<String>>(emptyList())
    private var editing by mutableStateOf<Event?>(null)
    private var showCourses by mutableStateOf(false)
    private var infoMessage by mutableStateOf<String?>(null)
    private var focus by mutableStateOf<String?>(null)
    private var categories by mutableStateOf<List<Category>>(emptyList())
    private var taskHistory by mutableStateOf<List<Event>>(emptyList())
    private var editingTask by mutableStateOf<Event?>(null)
    private var showCategories by mutableStateOf(false)

    private var versionName by mutableStateOf("")
    private var updateMessage by mutableStateOf<String?>(null)
    private var updateBusy by mutableStateOf(false)
    private var pendingUpdate by mutableStateOf<UpdateInfo?>(null)
    private var waitingInstallPermission = false
    private var driveStatus by mutableStateOf("Drive לא מחובר")
    private var driveBusy by mutableStateOf(false)
    private var driveFolderUrl by mutableStateOf<String?>(null)
    private var driveSetupHint by mutableStateOf<String?>(null)
    private var installReceiver: BroadcastReceiver? = null

    private val signInLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            lifecycleScope.launch {
                try {
                    val account = driveAuth.accountFromSignInIntent(result.data)
                    continueWithAccount(account)
                } catch (e: Exception) {
                    driveBusy = false
                    driveStatus = if (result.resultCode != RESULT_OK && e !is ApiException) {
                        "בחירת חשבון בוטלה"
                    } else {
                        describeDriveError(e)
                    }
                    driveSetupHint = cloudSetupHint()
                }
            }
        }

    private val consentLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != RESULT_OK) {
                driveBusy = false
                driveStatus = "לא אושרה גישה ל-Drive"
                return@registerForActivityResult
            }
            lifecycleScope.launch {
                val account = driveAuth.lastAccount()
                if (account == null) {
                    driveBusy = false
                    driveStatus = "אין חשבון מחובר — נסה שוב"
                    return@launch
                }
                continueWithAccount(account)
            }
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) importFrom(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        store = ScheduleStore(this)
        driveSync = DriveSync(this, store)
        driveAuth = DriveAuth(this)
        versionName = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        driveFolderUrl = driveSync.folderUrl
        if (driveFolderUrl != null) driveStatus = "מחובר ל-Drive"
        refresh()

        setContent {
            TimeTheme {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Screen()
                }
            }
        }

        installReceiver = ApkInstaller.registerStatusReceiver(this) { status, message ->
            when (status) {
                PackageInstaller.STATUS_PENDING_USER_ACTION ->
                    updateMessage = message ?: "אשר את ההתקנה במסך שנפתח"
                PackageInstaller.STATUS_SUCCESS ->
                    updateMessage = "עודכן בהצלחה — אפשר לפתוח מחדש"
                else -> updateMessage = message
            }
            updateBusy = false
        }

        lifecycleScope.launch { trySilentDriveSync() }
    }

    override fun onDestroy() {
        installReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (_: Exception) {
            }
        }
        installReceiver = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        if (::store.isInitialized) refresh()
        if (waitingInstallPermission && canInstallPackages()) {
            waitingInstallPermission = false
            pendingUpdate?.let { installUpdate(it) }
        }
    }

    private fun refresh() {
        monthEvents = store.forMonth(calendarMonth)
        weekStart(selectedDay).let { weekEvents = store.forRange(it, it.plusDays(6)) }
        dayEvents = store.forDay(selectedDay)
        upcoming = store.upcoming(limit = 10)
        courses = store.courses()
        categories = store.categories()
        CategoryStyle.update(categories)
        taskHistory = store.taskHistory()
        driveFolderUrl = driveSync.folderUrl
    }

    private fun selectDay(day: LocalDate) {
        selectedDay = day
        calendarMonth = YearMonth.from(day)
        refresh()
    }

    private fun changed() {
        refresh()
        syncDrive(showErrors = false)
    }

    private fun importFrom(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: error("לא ניתן לקרוא את הקובץ")
            val count = store.importEvents(JSONObject(text))
            infoMessage = if (count > 0) "יובאו $count אירועים ✓" else "לא נמצאו אירועים בקובץ"
            store.all().firstOrNull { !it.date.isBefore(LocalDate.now()) }?.let { selectDay(it.date) }
            changed()
        } catch (e: Exception) {
            infoMessage = "ייבוא נכשל: ${e.message?.take(80)}"
        }
    }

    // ---- Drive ----

    private fun syncDrive(showErrors: Boolean) {
        if (driveBusy) return
        driveBusy = true
        driveSetupHint = null
        if (showErrors) driveStatus = "מסנכרן ל-Drive…"
        lifecycleScope.launch {
            try {
                beginDriveSync(interactive = showErrors)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                driveBusy = false
                if (showErrors) {
                    driveStatus = describeDriveError(e)
                    driveSetupHint = cloudSetupHint()
                }
            }
        }
    }

    private suspend fun trySilentDriveSync() {
        try {
            beginDriveSync(interactive = false)
        } catch (_: Exception) {
            driveBusy = false
        }
    }

    private suspend fun beginDriveSync(interactive: Boolean) {
        val existing = driveAuth.lastAccount()
        if (existing != null) {
            continueWithAccount(existing)
            return
        }
        if (!interactive) {
            driveBusy = false
            return
        }
        driveStatus = "בוחר חשבון Google…"
        signInLauncher.launch(driveAuth.signInIntent())
    }

    private suspend fun continueWithAccount(account: com.google.android.gms.auth.api.signin.GoogleSignInAccount) {
        when (val tokenResult = driveAuth.accessTokenFor(account)) {
            is DriveAuth.TokenResult.Success -> pushPullWithToken(tokenResult.token)
            is DriveAuth.TokenResult.NeedsUserConsent -> {
                val intent = tokenResult.intent
                if (intent == null) {
                    driveBusy = false
                    driveStatus = "צריך אישור Drive אבל לא התקבל מסך אישור"
                    driveSetupHint = cloudSetupHint()
                } else {
                    driveStatus = "מאשר גישה ל-Drive…"
                    consentLauncher.launch(intent)
                }
            }
            is DriveAuth.TokenResult.Failed -> {
                driveBusy = false
                driveStatus = tokenResult.message
                driveSetupHint = cloudSetupHint()
            }
        }
    }

    private suspend fun pushPullWithToken(token: String) {
        try {
            driveStatus = "מסנכרן…"
            withContext(Dispatchers.IO) { driveSync.sync(token) }
            refresh()
            driveStatus = "סונכרן ל-Drive ✓"
            driveSetupHint = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            driveStatus = describeDriveError(e)
            driveSetupHint = cloudSetupHint()
        } finally {
            driveBusy = false
        }
    }

    private fun cloudSetupHint(): String {
        val sha1 = AppSigning.sha1(this)
        return "אם Access blocked / 403: ב-Google Cloud → Audience\n" +
            "Publish app — או הוסף Test user את המייל שבחרת.\n" +
            "Android client: $packageName\nSHA-1: $sha1"
    }

    private fun describeDriveError(e: Exception): String = when {
        e is ApiException && e.statusCode == CommonStatusCodes.DEVELOPER_ERROR ->
            "שגיאת רישום (10): צריך Android Client ב-Google Cloud לחבילה $packageName"
        e is ApiException && e.statusCode == CommonStatusCodes.NETWORK_ERROR -> "אין חיבור לרשת"
        e is ApiException && e.statusCode == 12501 ->
            "הגישה נחסמה (403). הוסף Test user או פרסם את האפליקציה ב-Audience"
        e is ApiException -> "שגיאת Google (${e.statusCode}): ${e.message?.take(80)}"
        e is DriveException -> "שגיאת Drive (${e.code}): ${e.message?.take(60)}"
        e is java.io.IOException -> "שגיאת רשת: ${e.message?.take(60)}"
        else -> e.message?.take(100) ?: "סנכרון נכשל"
    }

    private fun openUrl(url: String) {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    }

    // ---- Updates ----

    private fun checkForUpdate() {
        if (updateBusy) return
        updateBusy = true
        updateMessage = "בודק ב-GitHub…"
        pendingUpdate = null
        lifecycleScope.launch {
            try {
                val info = withContext(Dispatchers.IO) { UpdateChecker().latest() }
                if (isNewer(info.versionName, versionName)) {
                    pendingUpdate = info
                    updateMessage = "יש גרסה חדשה: ${info.versionName}"
                } else {
                    updateMessage = "מעודכן ($versionName)"
                }
            } catch (_: Exception) {
                updateMessage = "בדיקת עדכון נכשלה"
            } finally {
                updateBusy = false
            }
        }
    }

    private fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || packageManager.canRequestPackageInstalls()

    private fun requestInstallPermission() {
        waitingInstallPermission = true
        updateMessage = "אפשר התקנה מאפליקציה זו ואז לחץ שוב על עדכון"
        startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName")))
    }

    private fun installUpdate(info: UpdateInfo) {
        val apkUrl = info.apkUrl
        if (apkUrl.isNullOrBlank()) {
            updateMessage = "לא נמצא קובץ APK ב-Release"
            return
        }
        if (!canInstallPackages()) {
            pendingUpdate = info
            requestInstallPermission()
            return
        }
        if (updateBusy) return
        updateBusy = true
        pendingUpdate = null
        updateMessage = "מוריד מ-GitHub…"
        lifecycleScope.launch {
            try {
                val apk = withContext(Dispatchers.IO) {
                    val file = File(File(cacheDir, "updates").apply { mkdirs() }, "update.apk")
                    UpdateChecker().downloadApk(apkUrl, file) { downloaded, total ->
                        val text = if (total > 0) {
                            "מוריד… ${(downloaded * 100 / total).toInt().coerceIn(0, 100)}%"
                        } else {
                            "מוריד… ${downloaded / (1024 * 1024)} MB"
                        }
                        runOnUiThread { updateMessage = text }
                    }
                    file
                }
                updateMessage = "מתקין…"
                withContext(Dispatchers.IO) { ApkInstaller.install(this@MainActivity, apk) }
                updateMessage = "אשר את ההתקנה במסך שנפתח"
                launch {
                    kotlinx.coroutines.delay(60_000)
                    if (updateBusy) updateBusy = false
                }
            } catch (e: Exception) {
                updateMessage = "העדכון נכשל: ${e.message?.take(100)}"
                updateBusy = false
                try {
                    openUrl(info.releaseUrl)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun isNewer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote)
        val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }
            val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    // ---- UI ----

    @Composable
    private fun Screen() {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            LazyColumn(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = PaddingValues(vertical = 16.dp),
            ) {
                item { Header() }

                item { TaskTimerCard() }

                updateMessage?.let { msg -> item { Text(msg, style = MaterialTheme.typography.bodySmall) } }
                infoMessage?.let { msg ->
                    item { Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
                }

                item {
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                FilterChip(selected = !weekMode, onClick = { weekMode = false }, label = { Text("חודש") })
                                FilterChip(selected = weekMode, onClick = { weekMode = true }, label = { Text("שבוע") })
                            }
                            GroupLegend(focus = focus, onFocus = { focus = it })
                            if (weekMode) WeekCalendar(
                                selectedDay = selectedDay,
                                events = weekEvents,
                                focus = focus,
                                onWeekChange = { selectDay(it) },
                                onDayClick = { selectDay(it) },
                            ) else MonthCalendar(
                                month = calendarMonth,
                                selectedDay = selectedDay,
                                events = monthEvents,
                                focus = focus,
                                onMonthChange = {
                                    calendarMonth = it
                                    monthEvents = store.forMonth(it)
                                },
                                onDayClick = { selectDay(it) },
                            )
                        }
                    }
                }

                item {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            dayTitle(selectedDay),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        if (selectedDay != LocalDate.now()) {
                            TextButton(onClick = { selectDay(LocalDate.now()) }) { Text("היום") }
                        }
                        Button(onClick = { editing = newEvent(selectedDay) }) { Text("+ אירוע") }
                    }
                }

                if (dayEvents.isEmpty()) {
                    item { Text("אין אירועים ביום הזה.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                items(dayEvents, key = { "day-" + it.id }) { e ->
                    EventRow(
                        e,
                        showDate = false,
                        onDoneToggle = if (classCanBeDone(e)) {{ toggleClassDone(e) }} else null,
                    ) { if (e.kind == EventKind.TASK) editingTask = e else editing = e }
                }

                item {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    Text("הקרובים", style = MaterialTheme.typography.titleMedium)
                }
                if (upcoming.isEmpty()) {
                    item {
                        Text(
                            "אין אירועים קרובים. אפשר להוסיף ידנית או לייבא קובץ (📥).",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(upcoming, key = { "up-" + it.id }) { e ->
                    EventRow(
                        e,
                        showDate = true,
                        onDoneToggle = if (classCanBeDone(e)) {{ toggleClassDone(e) }} else null,
                    ) {
                        selectDay(e.date)
                        editing = e
                    }
                }

                item {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                    OutlinedButton(
                        onClick = { syncDrive(showErrors = true) },
                        enabled = !driveBusy,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (driveBusy) {
                            CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Text("סנכרן ל-Google Drive")
                        }
                    }
                }
                item { Text(driveStatus, style = MaterialTheme.typography.bodySmall) }
                driveSetupHint?.let { hint ->
                    item { Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
                driveFolderUrl?.let { url ->
                    item { TextButton(onClick = { openUrl(url) }) { Text("פתח תיקייה ב-Drive") } }
                }
            }
        }

        editing?.let { e -> EditEventDialog(e, onDone = { editing = null }) }
        editingTask?.let { e -> TaskDialog(e, onDone = { editingTask = null }) }
        if (showCourses) CoursesDialog(onDone = { showCourses = false })
        if (showCategories) CategoriesDialog(onDone = { showCategories = false })

        pendingUpdate?.let { info ->
            AlertDialog(
                onDismissRequest = { if (!updateBusy) pendingUpdate = null },
                title = { Text("יש עדכון") },
                text = { Text("גרסה ${info.versionName} זמינה ב-GitHub. להתקין עכשיו?") },
                confirmButton = {
                    TextButton(onClick = { installUpdate(info) }, enabled = !updateBusy) {
                        Text(if (updateBusy) "מוריד…" else "התקן")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { pendingUpdate = null }, enabled = !updateBusy) { Text("אחר כך") }
                },
            )
        }
    }

    @Composable
    private fun Header() {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("עוזר זמן", style = MaterialTheme.typography.headlineMedium)
                Text(
                    "גרסה $versionName",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = { showCategories = true }) { Text("🏷", fontSize = 18.sp) }
            IconButton(onClick = { showCourses = true }) { Text("📚", fontSize = 20.sp) }
            IconButton(onClick = { importLauncher.launch(arrayOf("application/json", "text/*", "*/*")) }) {
                Text("📥", fontSize = 20.sp)
            }
            IconButton(onClick = { checkForUpdate() }, enabled = !updateBusy) {
                if (updateBusy) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                } else {
                    Text("↻", fontSize = 26.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    @Composable
    private fun EventRow(e: Event, showDate: Boolean, onDoneToggle: (() -> Unit)? = null, onClick: () -> Unit) {
        val color = if (e.kind == EventKind.EXAM) Color(0xFFB3261E) else CategoryStyle.color(e.group)
        Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .width(6.dp)
                        .fillMaxHeight()
                        .background(color, RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)),
                )
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp).weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(e.title.ifBlank { e.course }, fontWeight = FontWeight.SemiBold)
                        if (e.kind != EventKind.CLASS) {
                            Text(e.kind.label, color = color, style = MaterialTheme.typography.labelMedium)
                        }
                        if (e.done) {
                            Text("בוצע", color = color, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    val meta = buildList {
                        if (showDate) add(shortDate(e.date))
                        timeRange(e)?.let(::add)
                        if (e.course.isNotBlank() && e.title.isNotBlank() && !e.title.contains(e.course)) add(e.course)
                    }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (e.note.isNotBlank() && e.kind != EventKind.TASK) Text(e.note, style = MaterialTheme.typography.bodySmall)
                    classOverlapNote(e)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (onDoneToggle != null) {
                    TextButton(onClick = onDoneToggle, modifier = Modifier.padding(end = 4.dp)) {
                        Text(if (e.done) "בטל" else "בוצע")
                    }
                }
            }
        }
    }

    private fun classOverlapNote(e: Event): String? {
        if (!e.done || e.kind != EventKind.CLASS) return null
        val now = System.currentTimeMillis()
        val overlaps = store.all().any { it.kind == EventKind.TASK && taskOverlapsClass(it, e, now) }
        return if (overlaps) "זמן שחופף למשימה לא נספר פעמיים." else null
    }

    private fun toggleClassDone(e: Event) {
        store.upsert(e.copy(done = !e.done))
        changed()
    }

    @Composable
    private fun EditEventDialog(event: Event, onDone: () -> Unit) {
        val isNew = store.all().none { it.id == event.id }
        var title by remember(event.id) { mutableStateOf(event.title) }
        var course by remember(event.id) { mutableStateOf(event.course) }
        var kind by remember(event.id) { mutableStateOf(event.kind) }
        var group by remember(event.id) { mutableStateOf(event.group) }
        var dateText by remember(event.id) { mutableStateOf(event.date.format(inputDateFormat)) }
        var startText by remember(event.id) { mutableStateOf(event.start?.format(timeFormat).orEmpty()) }
        var endText by remember(event.id) { mutableStateOf(event.end?.format(timeFormat).orEmpty()) }
        var note by remember(event.id) { mutableStateOf(event.note) }
        var error by remember(event.id) { mutableStateOf<String?>(null) }
        var confirmDelete by remember(event.id) { mutableStateOf(false) }

        if (!confirmDelete) AlertDialog(
            onDismissRequest = onDone,
            title = { Text(if (isNew) "אירוע חדש" else "עריכת אירוע") },
            text = {
                Column(
                    Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(title, { title = it; error = null }, label = { Text("כותרת") }, singleLine = true)
                    OutlinedTextField(course, { course = it }, label = { Text("קורס (לא חובה)") }, singleLine = true)
                    if (courses.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            courses.take(3).forEach { c ->
                                FilterChip(selected = course == c, onClick = { course = c }, label = { Text(c, maxLines = 1) })
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        EventKind.entries.forEach { k ->
                            FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) })
                        }
                    }
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        categories.forEach { g ->
                            FilterChip(selected = group == g.id, onClick = { group = g.id }, label = { Text(g.label) })
                        }
                    }
                    OutlinedTextField(
                        dateText,
                        { dateText = it; error = null },
                        label = { Text("תאריך (יום/חודש/שנה)") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            startText,
                            { startText = it; error = null },
                            label = { Text("התחלה") },
                            placeholder = { Text("09:00") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedTextField(
                            endText,
                            { endText = it; error = null },
                            label = { Text("סיום") },
                            placeholder = { Text("12:00") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                    }
                    OutlinedTextField(note, { note = it }, label = { Text("הערה") })
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (!isNew) {
                        TextButton(onClick = { confirmDelete = true }) {
                            Text("מחק אירוע", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val date = parseDate(dateText)
                    val start = parseTime(startText)
                    val end = parseTime(endText)
                    when {
                        title.isBlank() && course.isBlank() -> error = "הזן כותרת או קורס"
                        date == null -> error = "תאריך לא תקין (למשל 28/1/2027)"
                        startText.isNotBlank() && start == null -> error = "שעת התחלה לא תקינה"
                        endText.isNotBlank() && end == null -> error = "שעת סיום לא תקינה"
                        else -> {
                            store.upsert(
                                event.copy(
                                    title = title.trim(),
                                    course = course.trim(),
                                    kind = kind,
                                    group = group,
                                    date = date,
                                    start = start,
                                    end = end,
                                    note = note.trim(),
                                ),
                            )
                            selectDay(date)
                            changed()
                            onDone()
                        }
                    }
                }) { Text("שמור") }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("ביטול") } },
        )

        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("אישור מחיקה") },
                text = { Text("למחוק את האירוע «${event.title.ifBlank { event.course }}»? הפעולה לא תתבצע בלי האישור הזה.") },
                confirmButton = {
                    TextButton(onClick = {
                        store.delete(event.id)
                        changed()
                        confirmDelete = false
                        onDone()
                    }) { Text("מחק", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("ביטול") } },
            )
        }
    }

    @Composable
    private fun TaskTimerCard() {
        val ongoing = taskHistory.firstOrNull { it.end == null && it.start != null }
            ?: store.all().firstOrNull { it.kind == EventKind.TASK && it.end == null && it.start != null }
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        var showHistory by remember { mutableStateOf(false) }
        var showToday by remember { mutableStateOf(false) }
        var summaryByCategory by remember { mutableStateOf(false) }
        LaunchedEffect(ongoing?.id) {
            while (store.all().any { it.kind == EventKind.TASK && it.end == null && it.start != null }) {
                now = System.currentTimeMillis()
                delay(1000)
            }
        }
        val today = LocalDate.now()
        val todayEvents = store.forDay(today)
        val todayTasks = taskHistory.filter { it.date == today }
        val todayClasses = todayEvents.filter { classCanBeDone(it) }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("משימות", style = MaterialTheme.typography.titleMedium)
                if (ongoing != null) {
                    Text(ongoing.title.ifBlank { "משימה פעילה" }, fontWeight = FontWeight.SemiBold)
                    val started = ongoing.date.atTime(ongoing.start).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    Text(formatElapsed(now - started), style = MaterialTheme.typography.headlineMedium)
                    Text("פעילה מ-${ongoing.start!!.format(timeFormat)}", style = MaterialTheme.typography.bodySmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { editingTask = ongoing }) { Text("פתח") }
                        OutlinedButton(onClick = {
                            store.upsert(ongoing.copy(end = LocalTime.now().withSecond(0).withNano(0)))
                            changed()
                        }) { Text("סיים") }
                    }
                }
                Button(onClick = { editingTask = newTask(selectedDay) }, modifier = Modifier.fillMaxWidth()) {
                    Text("משימה")
                }

                HorizontalDivider()
                Text("סיכום היום", style = MaterialTheme.typography.labelLarge)
                TaskDaySummary(
                    events = todayEvents,
                    now = now,
                    byCategory = summaryByCategory,
                    onByCategoryChange = { summaryByCategory = it },
                )

                HorizontalDivider()
                TextButton(onClick = { showToday = !showToday }) {
                    val todayMin = dayWorkMinutes(todayEvents, now)
                    val todayCount = todayTasks.size + todayClasses.size
                    Text(
                        if (showToday) "הסתר את המשימות של היום"
                        else "המשימות של היום ($todayCount) · ${formatMinutes(todayMin)}",
                    )
                }
                if (showToday) {
                    TaskDaySummary(
                        events = todayEvents,
                        now = now,
                        byCategory = summaryByCategory,
                        onByCategoryChange = { summaryByCategory = it },
                    )
                    if (todayTasks.isEmpty() && todayClasses.isEmpty()) {
                        Text("אין משימות היום.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    todayClasses.forEach { e ->
                        ClassDoneRow(e, now)
                    }
                    todayTasks.forEach { e -> TaskHistoryRow(e) }
                }

                TextButton(onClick = { showHistory = !showHistory }) {
                    Text(if (showHistory) "הסתר היסטוריה" else "היסטוריה")
                }
                if (showHistory) {
                    if (taskHistory.isEmpty()) {
                        Text("אין היסטוריה.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    taskHistory.forEach { e -> TaskHistoryRow(e) }
                }
            }
        }
    }

    @Composable
    private fun TaskDaySummary(
        events: List<Event>,
        now: Long,
        byCategory: Boolean,
        onByCategoryChange: (Boolean) -> Unit,
    ) {
        val totalMin = dayWorkMinutes(events, now)
        Text("סה״כ ${formatMinutes(totalMin)}", fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = !byCategory, onClick = { onByCategoryChange(false) }, label = { Text("הכול") })
            FilterChip(selected = byCategory, onClick = { onByCategoryChange(true) }, label = { Text("לפי קטגוריה") })
        }
        if (byCategory) {
            val byCat = dayWorkByCategory(events, now).entries.sortedByDescending { it.value }
            if (byCat.isEmpty()) {
                Text("אין עדיין זמן רשום היום.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            byCat.forEach { (id, minutes) ->
                val label = categories.find { it.id == id }?.label ?: "ללא קטגוריה"
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(CategoryStyle.color(id), RoundedCornerShape(5.dp)))
                    Text("$label · ${formatMinutes(minutes)}", Modifier.padding(horizontal = 8.dp))
                }
            }
        }
    }

    @Composable
    private fun ClassDoneRow(e: Event, now: Long) {
        val overlaps = store.all().any { it.kind == EventKind.TASK && taskOverlapsClass(it, e, now) }
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).background(CategoryStyle.color(e.group), RoundedCornerShape(5.dp)))
            Column(Modifier.weight(1f).padding(horizontal = 8.dp).clickable { editing = e }) {
                Text(e.title.ifBlank { e.course }, fontWeight = FontWeight.Medium)
                val meta = buildList {
                    add("שיעור")
                    timeRange(e)?.let(::add)
                    if (e.done) add("בוצע")
                    if (e.done && overlaps) add("חפיפה עם משימה לא נספרת פעמיים")
                }.joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { toggleClassDone(e) }) {
                Text(if (e.done) "בטל" else "בוצע")
            }
        }
    }

    @Composable
    private fun TaskHistoryRow(e: Event) {
        Row(
            Modifier.fillMaxWidth().clickable { editingTask = e }.padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).background(CategoryStyle.color(e.group), RoundedCornerShape(5.dp)))
            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                Text(e.title.ifBlank { "משימה ללא שם" }, fontWeight = FontWeight.Medium)
                val meta = buildList {
                    add(shortDate(e.date))
                    if (e.end == null && e.start != null) add("פעילה")
                    timeRange(e)?.let(::add)
                    if (e.end != null) taskDuration(e)?.let(::add)
                }.joinToString(" · ")
                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun TaskDialog(task: Event, onDone: () -> Unit) {
        val isNew = store.all().none { it.id == task.id }
        var title by remember(task.id) { mutableStateOf(task.title) }
        var group by remember(task.id) { mutableStateOf(task.group) }
        var group2 by remember(task.id) { mutableStateOf("") }
        var dateText by remember(task.id) { mutableStateOf(task.date.format(inputDateFormat)) }
        var startText by remember(task.id) { mutableStateOf(task.start?.format(timeFormat).orEmpty()) }
        var endText by remember(task.id) { mutableStateOf(task.end?.format(timeFormat).orEmpty()) }
        var note by remember(task.id) { mutableStateOf(task.note) }
        var error by remember(task.id) { mutableStateOf<String?>(null) }
        var confirmDelete by remember(task.id) { mutableStateOf(false) }
        var confirmSwitch by remember(task.id) { mutableStateOf(false) }
        var pendingStart by remember(task.id) { mutableStateOf<LocalTime?>(null) }
        var pendingClose by remember(task.id) { mutableStateOf(true) }

        fun otherRunning(): Event? = store.all().firstOrNull {
            it.kind == EventKind.TASK && it.end == null && it.start != null && it.id != task.id
        }

        fun stopOtherRunning(now: LocalTime) {
            store.all().filter {
                it.kind == EventKind.TASK && it.end == null && it.start != null && it.id != task.id
            }.forEach { running ->
                var end = now
                if (running.start != null && end == running.start) end = running.start.plusMinutes(1)
                store.upsert(running.copy(end = end))
            }
        }

        fun persist(start: LocalTime?, end: LocalTime?, close: Boolean, switchIfNeeded: Boolean = false) {
            val date = parseDate(dateText)
            when {
                date == null -> error = "תאריך לא תקין"
                start == null -> error = "צריך שעת התחלה, או ללחוץ התחל או סיים"
                else -> {
                    val running = otherRunning()
                    if (end == null && running != null && !switchIfNeeded) {
                        pendingStart = start
                        pendingClose = close
                        confirmSwitch = true
                    } else {
                        if (end == null && running != null) stopOtherRunning(start)
                        store.upsert(
                            task.copy(
                                title = title.trim(),
                                kind = EventKind.TASK,
                                group = group,
                                group2 = "",
                                date = date,
                                start = start,
                                end = end,
                                note = note.trim(),
                            ),
                        )
                        selectDay(date)
                        changed()
                        if (close) onDone()
                    }
                }
            }
        }

        if (!confirmDelete && !confirmSwitch) AlertDialog(
            onDismissRequest = onDone,
            title = { Text(if (isNew) "משימה חדשה" else "עריכת משימה") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it; error = null }, label = { Text("שם המשימה (אפשר אחר כך)") }, singleLine = true)
                    if (categories.isEmpty()) {
                        Text("הקטגוריות יופיעו אחרי סנכרון מ-Drive.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            categories.forEach { g ->
                                FilterChip(
                                    selected = group == g.id,
                                    onClick = { group = g.id; group2 = "" },
                                    label = { Text(g.label) },
                                )
                            }
                        }
                    }
                    OutlinedTextField(
                        dateText, { dateText = it; error = null },
                        label = { Text("תאריך (יום/חודש/שנה)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(startText, { startText = it; error = null }, label = { Text("התחלה") }, placeholder = { Text("09:00") }, singleLine = true)
                            OutlinedButton(onClick = {
                                val start = if (startText.isBlank()) {
                                    LocalTime.now().withSecond(0).withNano(0)
                                } else {
                                    parseTime(startText)
                                }
                                if (startText.isNotBlank() && start == null) {
                                    error = "שעת התחלה לא תקינה"
                                } else {
                                    startText = start!!.format(timeFormat)
                                    endText = ""
                                    persist(start, null, close = true)
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("התחל") }
                        }
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            OutlinedTextField(endText, { endText = it; error = null }, label = { Text("סיום") }, placeholder = { Text("10:00") }, singleLine = true)
                            OutlinedButton(onClick = {
                                val now = LocalTime.now().withSecond(0).withNano(0)
                                val start = if (startText.isBlank()) now else parseTime(startText)
                                var end = if (endText.isBlank()) now else parseTime(endText)
                                when {
                                    startText.isNotBlank() && start == null -> error = "שעת התחלה לא תקינה"
                                    endText.isNotBlank() && end == null -> error = "שעת סיום לא תקינה"
                                    else -> {
                                        if (start != null && end == start) end = start.plusMinutes(1)
                                        startText = start!!.format(timeFormat)
                                        endText = end!!.format(timeFormat)
                                        persist(start, end, close = true)
                                    }
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text("סיים") }
                        }
                    }
                    if (otherRunning() != null) {
                        OutlinedButton(
                            onClick = {
                                val now = LocalTime.now().withSecond(0).withNano(0)
                                startText = now.format(timeFormat)
                                endText = ""
                                persist(now, null, close = true)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("החלף משימה") }
                    }
                    OutlinedTextField(note, { note = it }, label = { Text("הערות") })
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                    if (!isNew) {
                        TextButton(onClick = { confirmDelete = true }) {
                            Text("מחק משימה", color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val start = parseTime(startText)
                    var end = parseTime(endText).takeIf { endText.isNotBlank() }
                    if (start != null && end != null && end == start) end = start.plusMinutes(1)
                    persist(start, end, close = true)
                }) { Text("שמור") }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("ביטול") } },
        )
        if (confirmSwitch) {
            val running = otherRunning()
            val runningName = running?.title?.ifBlank { "משימה פעילה" } ?: "משימה פעילה"
            AlertDialog(
                onDismissRequest = { confirmSwitch = false },
                title = { Text("להחליף משימה?") },
                text = { Text("המשימה «$runningName» עדיין רצה. להחליף אותה במשימה החדשה? המשימה הנוכחית תסתיים עכשיו.") },
                confirmButton = {
                    TextButton(onClick = {
                        val start = pendingStart ?: LocalTime.now().withSecond(0).withNano(0)
                        confirmSwitch = false
                        persist(start, null, close = pendingClose, switchIfNeeded = true)
                    }) { Text("החלף") }
                },
                dismissButton = { TextButton(onClick = { confirmSwitch = false }) { Text("ביטול") } },
            )
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false },
                title = { Text("אישור מחיקה") },
                text = { Text("למחוק את המשימה «${task.title.ifBlank { "משימה ללא שם" }}»? הפעולה לא תתבצע בלי האישור הזה.") },
                confirmButton = {
                    TextButton(onClick = {
                        store.delete(task.id)
                        changed()
                        confirmDelete = false
                        onDone()
                    }) { Text("מחק", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("ביטול") } },
            )
        }
    }

    @Composable
    private fun CategoriesDialog(onDone: () -> Unit) {
        var label by remember { mutableStateOf("") }
        var vacation by remember { mutableStateOf(false) }
        var toDelete by remember { mutableStateOf<Category?>(null) }
        val palette = listOf(0xFF2E9D5B, 0xFF8E6BBF, 0xFF2B7BD6, 0xFFE0A526, 0xFF8D8D8D, 0xFFC45C26, 0xFF3F4FA8)
        var color by remember { mutableStateOf(palette.first()) }
        if (toDelete == null) AlertDialog(
            onDismissRequest = onDone,
            title = { Text("קטגוריות") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (categories.isEmpty()) Text("אין קטגוריות עדיין. אפשר להוסיף כאן, או לסנכרן מ-Drive.")
                    categories.forEach { c ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).background(Color(c.color), RoundedCornerShape(6.dp)))
                            Text(c.label + if (c.vacation) " · חופשה" else "", Modifier.weight(1f).padding(horizontal = 8.dp))
                            TextButton(onClick = { toDelete = c }) {
                                Text("מחק", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                    HorizontalDivider()
                    OutlinedTextField(label, { label = it }, label = { Text("קטגוריה חדשה") }, singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        palette.forEach { swatch ->
                            Box(
                                Modifier.size(22.dp).background(Color(swatch), RoundedCornerShape(11.dp))
                                    .clickable { color = swatch }
                                    .then(if (color == swatch) Modifier.padding(0.dp) else Modifier),
                            )
                        }
                    }
                    FilterChip(selected = vacation, onClick = { vacation = !vacation }, label = { Text("מסמנת חופשה") })
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = label.trim()
                    if (name.isNotEmpty()) {
                        store.saveCategories(categories + Category(store.newId(), name, color, vacation))
                        label = ""
                        vacation = false
                        changed()
                    }
                }) { Text("הוסף") }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("סגור") } },
        )
        toDelete?.let { c ->
            val used = store.all().count { it.group == c.id || it.group2 == c.id }
            AlertDialog(
                onDismissRequest = { toDelete = null },
                title = { Text("אישור מחיקה") },
                text = {
                    Text(
                        "למחוק את הקטגוריה «${c.label}»?" +
                            if (used > 0) " היא מופיעה ב-$used אירועים. האירועים עצמם לא יימחקו, אבל יאבדו את הצבע שלה."
                            else " הפעולה לא תתבצע בלי האישור הזה.",
                    )
                },
                confirmButton = {
                    TextButton(onClick = {
                        store.saveCategories(categories.filterNot { it.id == c.id })
                        if (focus == c.id) focus = null
                        changed()
                        toDelete = null
                    }) { Text("מחק", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { toDelete = null }) { Text("ביטול") } },
            )
        }
    }

    @Composable
    private fun CoursesDialog(onDone: () -> Unit) {
        var toDelete by remember { mutableStateOf<String?>(null) }
        val all = store.all()
        if (toDelete == null) AlertDialog(
            onDismissRequest = onDone,
            title = { Text("קורסים") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (courses.isEmpty()) Text("עדיין אין קורסים.")
                    courses.forEach { c ->
                        val list = all.filter { it.course == c }
                        if (list.isEmpty()) return@forEach
                        val range = "${shortDate(list.first().date)} – ${shortDate(list.last().date)}"
                        val exams = list.count { it.kind == EventKind.EXAM }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(12.dp).background(CategoryStyle.color(list.first().group), RoundedCornerShape(6.dp)))
                            Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                                Text(c, fontWeight = FontWeight.SemiBold)
                                Text(
                                    "${list.size} אירועים · $range" + if (exams > 0) " · $exams מבחנים" else "",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                            TextButton(onClick = {
                                list.firstOrNull()?.let { selectDay(it.date) }
                                onDone()
                            }) { Text("הצג") }
                            TextButton(onClick = { toDelete = c }) {
                                Text("מחק", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = onDone) { Text("סגור") } },
        )
        toDelete?.let { c ->
            AlertDialog(
                onDismissRequest = { toDelete = null },
                title = { Text("אישור מחיקה") },
                text = {
                    val n = store.all().count { it.course == c }
                    Text("למחוק את הקורס «$c» ואת כל $n האירועים שלו? הפעולה לא תתבצע בלי האישור הזה.")
                },
                confirmButton = {
                    TextButton(onClick = {
                        store.deleteCourse(c)
                        changed()
                        toDelete = null
                    }) { Text("מחק", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { toDelete = null }) { Text("ביטול") } },
            )
        }
    }

    private fun newEvent(day: LocalDate) = Event(id = store.newId(), date = day, title = "", group = categories.firstOrNull()?.id ?: "other")

    private fun newTask(day: LocalDate) = Event(
        id = "task-" + store.newId(),
        date = day,
        title = "",
        kind = EventKind.TASK,
        group = categories.firstOrNull { !it.vacation }?.id ?: "other",
    )
}

private val hebrew = Locale("he", "IL")
private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
private val inputDateFormat = DateTimeFormatter.ofPattern("d/M/yyyy")

private fun dayTitle(day: LocalDate): String {
    val name = day.dayOfWeek.getDisplayName(TextStyle.FULL, hebrew)
    val prefix = if (day == LocalDate.now()) "היום · " else ""
    return "$prefix$name ${day.format(inputDateFormat)}"
}

private fun shortDate(day: LocalDate): String =
    "${day.dayOfWeek.getDisplayName(TextStyle.SHORT, hebrew)} ${day.dayOfMonth}/${day.monthValue}"

private fun timeRange(e: Event): String? = when {
    e.start != null && e.end != null -> "${e.start.format(timeFormat)}–${e.end.format(timeFormat)}"
    e.start != null && e.kind == EventKind.TASK -> "${e.start.format(timeFormat)}–…"
    e.start != null -> e.start.format(timeFormat)
    else -> null
}

private fun parseDate(text: String): LocalDate? {
    val parts = text.trim().split('/', '.', '-').map { it.trim() }
    if (parts.size != 3) return null
    return try {
        val d = parts[0].toInt()
        val m = parts[1].toInt()
        var y = parts[2].toInt()
        if (y < 100) y += 2000
        LocalDate.of(y, m, d)
    } catch (_: Exception) {
        null
    }
}


private fun millisToLocal(ms: Long): LocalDateTime =
    Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDateTime()

private fun formatClock(ms: Long): String = millisToLocal(ms).toLocalTime().format(timeFormat)

private fun formatElapsed(ms: Long): String {
    val total = (ms.coerceAtLeast(0) / 1000)
    val h = total / 3600
    val m = (total % 3600) / 60
    val sec = total % 60
    return "%d:%02d:%02d".format(h, m, sec)
}


private fun taskMinutes(e: Event, nowMs: Long): Long {
    val start = e.start ?: return 0
    val end = e.end
    if (end != null) {
        var minutes = java.time.Duration.between(start, end).toMinutes()
        if (minutes <= 0) minutes += 24 * 60
        return minutes
    }
    val started = e.date.atTime(start).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    return ((nowMs - started).coerceAtLeast(0) / 60000)
}

private fun formatMinutes(minutes: Long): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "$h שע׳ $m דק׳" else "$m דק׳"
}

private fun taskDuration(e: Event): String? {
    val start = e.start ?: return null
    val end = e.end ?: return null
    var minutes = java.time.Duration.between(start, end).toMinutes()
    if (minutes <= 0) minutes += 24 * 60
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "$h שע׳ $m דק׳" else "$m דק׳"
}

private fun parseTime(text: String): LocalTime? {
    val t = text.trim()
    if (t.isEmpty()) return null
    return try {
        val parts = t.split(':', '.')
        LocalTime.of(parts[0].toInt(), parts.getOrNull(1)?.toInt() ?: 0)
    } catch (_: Exception) {
        null
    }
}

private val Heebo = FontFamily(Font(R.font.heebo))

@Composable
private fun TimeTheme(content: @Composable () -> Unit) {
    val colors = if (isSystemInDarkTheme()) {
        darkColorScheme(
            primary = Color(0xFFA9B4F0),
            secondary = Color(0xFFC4B5E8),
            background = Color(0xFF13141B),
            surface = Color(0xFF1C1E27),
        )
    } else {
        lightColorScheme(
            primary = Color(0xFF3F4FA8),
            secondary = Color(0xFF6B5BA8),
            background = Color(0xFFF4F5FA),
            surface = Color(0xFFFFFFFF),
        )
    }
    val base = Typography()
    val typography = Typography(
        headlineMedium = base.headlineMedium.copy(fontFamily = Heebo, fontWeight = FontWeight.Bold),
        titleMedium = base.titleMedium.copy(fontFamily = Heebo, fontWeight = FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.copy(fontFamily = Heebo),
        bodyMedium = base.bodyMedium.copy(fontFamily = Heebo),
        bodySmall = base.bodySmall.copy(fontFamily = Heebo),
        labelLarge = base.labelLarge.copy(fontFamily = Heebo),
        labelSmall = base.labelSmall.copy(fontFamily = Heebo),
    )
    MaterialTheme(colorScheme = colors, typography = typography, content = content)
}
