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
    private var focus by mutableStateOf<EventGroup?>(null)
    private var runningTask by mutableStateOf<RunningTask?>(null)
    private var taskHistory by mutableStateOf<List<Event>>(emptyList())
    private var showStartTask by mutableStateOf(false)
    private var showManualTask by mutableStateOf(false)
    private var showEditStart by mutableStateOf(false)
    private var pendingStartTitle by mutableStateOf<String?>(null)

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
        runningTask = store.runningTask()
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
                items(dayEvents, key = { "day-" + it.id }) { e -> EventRow(e, showDate = false) { editing = e } }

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
                    EventRow(e, showDate = true) {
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
        if (showCourses) CoursesDialog(onDone = { showCourses = false })
        if (showStartTask) StartTaskDialog(onDone = { showStartTask = false })
        if (showManualTask) ManualTaskDialog(onDone = { showManualTask = false })
        if (showEditStart) EditRunningStartDialog(onDone = { showEditStart = false })
        pendingStartTitle?.let { title ->
            AlertDialog(
                onDismissRequest = { pendingStartTitle = null },
                title = { Text("יש משימה פעילה") },
                text = { Text("לסיים את «${runningTask?.title.orEmpty()}» ולהתחיל את «$title»?") },
                confirmButton = {
                    TextButton(onClick = {
                        finishRunningTask()
                        store.startTask(title)
                        pendingStartTitle = null
                        changed()
                    }) { Text("סיים והתחל") }
                },
                dismissButton = { TextButton(onClick = { pendingStartTitle = null }) { Text("ביטול") } },
            )
        }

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
    private fun EventRow(e: Event, showDate: Boolean, onClick: () -> Unit) {
        val color = if (e.kind == EventKind.EXAM) Color(0xFFB3261E) else e.group.color
        Card(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
            Row(Modifier.height(androidx.compose.foundation.layout.IntrinsicSize.Min)) {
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
                    }
                    val meta = buildList {
                        if (showDate) add(shortDate(e.date))
                        timeRange(e)?.let(::add)
                        if (e.course.isNotBlank() && e.title.isNotBlank() && !e.title.contains(e.course)) add(e.course)
                    }.joinToString(" · ")
                    if (meta.isNotBlank()) {
                        Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (e.note.isNotBlank()) Text(e.note, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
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

        AlertDialog(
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
                        EventGroup.entries.forEach { g ->
                            FilterChip(selected = group == g, onClick = { group = g }, label = { Text(g.label) })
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
                title = { Text("למחוק את האירוע?") },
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
        val running = runningTask
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(running?.startedAt) {
            while (runningTask != null) {
                now = System.currentTimeMillis()
                delay(1000)
            }
        }
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("שעון משימות", style = MaterialTheme.typography.titleMedium)
                if (running == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { showStartTask = true }) { Text("התחל משימה") }
                        OutlinedButton(onClick = { showManualTask = true }) { Text("רישום ידני") }
                    }
                } else {
                    Text(running.title, fontWeight = FontWeight.SemiBold)
                    Text(
                        formatElapsed(now - running.startedAt),
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    TextButton(onClick = { showEditStart = true }) {
                        Text("התחלה: ${formatClock(running.startedAt)} · שנה")
                    }
                    Button(onClick = { finishRunningTask(); changed() }, modifier = Modifier.fillMaxWidth()) {
                        Text("סיים")
                    }
                }
                if (taskHistory.isNotEmpty()) {
                    HorizontalDivider()
                    Text("היסטוריה", style = MaterialTheme.typography.labelLarge)
                    taskHistory.forEach { e ->
                        Row(
                            Modifier.fillMaxWidth().clickable { editing = e }.padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(e.title, fontWeight = FontWeight.Medium)
                                val meta = buildList {
                                    add(shortDate(e.date))
                                    timeRange(e)?.let(::add)
                                    taskDuration(e)?.let(::add)
                                }.joinToString(" · ")
                                Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable
    private fun StartTaskDialog(onDone: () -> Unit) {
        var title by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("התחל משימה") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it; error = null }, label = { Text("שם המשימה") }, singleLine = true)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val name = title.trim()
                    if (name.isEmpty()) {
                        error = "הזן שם למשימה"
                    } else if (store.runningTask() != null) {
                        pendingStartTitle = name
                        onDone()
                    } else {
                        store.startTask(name)
                        onDone()
                        refresh()
                    }
                }) { Text("התחל") }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("ביטול") } },
        )
    }

    @Composable
    private fun ManualTaskDialog(onDone: () -> Unit) {
        var title by remember { mutableStateOf("") }
        var dateText by remember { mutableStateOf(LocalDate.now().format(inputDateFormat)) }
        var startText by remember { mutableStateOf("") }
        var endText by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("רישום ידני") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it; error = null }, label = { Text("שם המשימה") }, singleLine = true)
                    OutlinedTextField(
                        dateText, { dateText = it; error = null },
                        label = { Text("תאריך (יום/חודש/שנה)") }, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(startText, { startText = it; error = null }, label = { Text("התחלה") }, placeholder = { Text("09:00") }, singleLine = true, modifier = Modifier.weight(1f))
                        OutlinedTextField(endText, { endText = it; error = null }, label = { Text("סיום") }, placeholder = { Text("10:00") }, singleLine = true, modifier = Modifier.weight(1f))
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val date = parseDate(dateText)
                    val start = parseTime(startText)
                    val end = parseTime(endText)
                    when {
                        title.isBlank() -> error = "הזן שם למשימה"
                        date == null -> error = "תאריך לא תקין"
                        start == null -> error = "שעת התחלה לא תקינה"
                        end == null -> error = "שעת סיום לא תקינה"
                        start == end -> error = "שעת הסיום צריכה להיות שונה משעת ההתחלה"
                        else -> {
                            saveTask(title.trim(), date, start, end)
                            selectDay(date)
                            changed()
                            onDone()
                        }
                    }
                }) { Text("שמור") }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("ביטול") } },
        )
    }

    @Composable
    private fun EditRunningStartDialog(onDone: () -> Unit) {
        val running = runningTask ?: return
        val start = millisToLocal(running.startedAt)
        var dateText by remember { mutableStateOf(start.toLocalDate().format(inputDateFormat)) }
        var timeText by remember { mutableStateOf(start.toLocalTime().format(timeFormat)) }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text("שעת התחלה") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(dateText, { dateText = it; error = null }, label = { Text("תאריך") }, singleLine = true)
                    OutlinedTextField(timeText, { timeText = it; error = null }, label = { Text("שעה") }, placeholder = { Text("09:00") }, singleLine = true)
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val date = parseDate(dateText)
                    val time = parseTime(timeText)
                    val millis = if (date != null && time != null) {
                        date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    } else null
                    when {
                        date == null -> error = "תאריך לא תקין"
                        time == null -> error = "שעה לא תקינה"
                        millis != null && millis > System.currentTimeMillis() -> error = "שעת ההתחלה לא יכולה להיות בעתיד"
                        else -> {
                            store.setRunningStart(millis!!)
                            onDone()
                            refresh()
                        }
                    }
                }) { Text("שמור") }
            },
            dismissButton = { TextButton(onClick = onDone) { Text("ביטול") } },
        )
    }

    private fun finishRunningTask() {
        val running = store.runningTask() ?: return
        val zone = ZoneId.systemDefault()
        val start = millisToLocal(running.startedAt)
        var end = LocalDateTime.now(zone)
        if (!end.isAfter(start)) end = start.plusMinutes(1)
        val note = if (end.toLocalDate() != start.toLocalDate()) "נמשכה אל ${end.toLocalDate().format(inputDateFormat)}" else ""
        saveTask(
            running.title,
            start.toLocalDate(),
            start.toLocalTime().withSecond(0).withNano(0),
            end.toLocalTime().withSecond(0).withNano(0),
            note,
        )
        store.clearRunningTask()
        selectDay(start.toLocalDate())
    }

    private fun saveTask(title: String, date: LocalDate, start: LocalTime, end: LocalTime, note: String = "") {
        store.upsert(
            Event(
                id = "task-" + store.newId(),
                date = date,
                title = title,
                kind = EventKind.TASK,
                group = EventGroup.OTHER,
                start = start,
                end = end,
                note = note,
            ),
        )
    }

    @Composable
    private fun CoursesDialog(onDone: () -> Unit) {
        var toDelete by remember { mutableStateOf<String?>(null) }
        val all = store.all()
        AlertDialog(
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
                            Box(Modifier.size(12.dp).background(list.first().group.color, RoundedCornerShape(6.dp)))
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
                title = { Text("למחוק את כל האירועים של $c?") },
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

    private fun newEvent(day: LocalDate) = Event(id = store.newId(), date = day, title = "")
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
