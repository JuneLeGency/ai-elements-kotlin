package dev.ai.elements.samples.backgroundwork

import android.Manifest
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.work.WorkInfo
import dev.ai.elements.scheduler.BackgroundAccess
import dev.ai.elements.scheduler.BackgroundSettings
import dev.ai.elements.scheduler.WorkScheduler
import java.text.DateFormat
import java.time.Duration
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    private val scheduler by lazy { WorkScheduler(this) }
    private val scope = CoroutineScope(Dispatchers.Main)
    private val content by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private lateinit var access: TextView
    private lateinit var records: TextView
    private var observer: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (16 * resources.displayMetrics.density).toInt()
        val scroll = ScrollView(this).apply {
            fitsSystemWindows = true
            setPadding(padding, padding, padding, padding)
            addView(content)
        }
        setContentView(scroll)
        label(24f).setText(R.string.title)
        label().setText(R.string.hint)
        access = label()
        action(R.string.once) { scheduler.once("once", Duration.ofSeconds(30)) }
        action(R.string.urgent) { scheduler.expedited("urgent") }
        action(R.string.periodic) { scheduler.periodic("periodic", Duration.ofMinutes(15), Duration.ofMinutes(1)) }
        action(R.string.cancel) { scheduler.cancelAll() }
        action(R.string.notifications) {
            if (Build.VERSION.SDK_INT >= 33 && !BackgroundAccess.read(this).notificationsEnabled &&
                !getPreferences(MODE_PRIVATE).getBoolean("asked", false)
            ) {
                getPreferences(MODE_PRIVATE).edit().putBoolean("asked", true).apply()
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
            } else {
                settings(BackgroundSettings.NOTIFICATIONS)
            }
        }
        action(R.string.battery) { settings(BackgroundSettings.BATTERY) }
        action(R.string.auto_start) { settings(BackgroundSettings.AUTO_START) }
        label().text = BackgroundAccess.guidance(this)
        action(R.string.app_power) { settings(BackgroundSettings.APP_POWER) }
        action(R.string.saver) { settings(BackgroundSettings.POWER_SAVER) }
        action(R.string.details) { settings(BackgroundSettings.APP_DETAILS) }
        action(R.string.clear) {
            scope.launch {
                scheduler.clearHistory()
                observe()
            }
        }
        records = label()
    }

    private fun label(size: Float = 15f) = TextView(this).apply {
        textSize = size
        content.addView(this)
    }

    private fun action(title: Int, perform: () -> Unit) {
        content.addView(Button(this).apply {
            setText(title)
            setOnClickListener { perform() }
        })
    }

    private fun settings(page: BackgroundSettings) {
        when (BackgroundAccess.launchSettings(this, page)) {
            page -> Unit
            null -> Toast.makeText(this, R.string.unavailable, Toast.LENGTH_LONG).show()
            else -> Toast.makeText(this, R.string.fallback, Toast.LENGTH_LONG).show()
        }
    }

    private fun flag(value: Boolean?) = getString(when (value) {
        null -> R.string.unknown
        true -> R.string.yes
        false -> R.string.no
    })

    override fun onResume() {
        super.onResume()
        val current = BackgroundAccess.read(this)
        access.text = getString(
            R.string.settings, current.manufacturer, Process.myPid(), flag(current.notificationsEnabled),
            flag(current.batteryExempt), flag(current.backgroundRestricted),
        )
        observe()
    }

    private fun observe() {
        observer?.cancel()
        observer = scope.launch {
            scheduler.work.collectLatest { work ->
                val history = scheduler.receipts()
                val format = DateFormat.getTimeInstance()
                records.text = buildString {
                    append(getString(R.string.counts, work.count { !it.state.isFinished }, history.size))
                    work.filter { it.state == WorkInfo.State.ENQUEUED }
                        .map { it.nextScheduleTimeMillis }
                        .filter { it in 1 until Long.MAX_VALUE }
                        .minOrNull()?.let { next ->
                            append("\n")
                            append(getString(R.string.earliest, DateFormat.getDateTimeInstance().format(Date(next))))
                        }
                    for (receipt in history) {
                        val run = receipt.run
                        append("\n\n")
                        append(getString(
                            R.string.record, run.mode, run.pid, run.attempt + 1,
                            format.format(Date(run.enqueuedAt)), format.format(Date(run.startedAt)),
                            format.format(Date(run.processStartedAt)), receipt.outcome,
                            receipt.elapsedMillis?.let { "$it ms" } ?: getString(R.string.unknown),
                        ))
                    }
                }
            }
        }
    }

    override fun onStop() {
        observer?.cancel()
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
