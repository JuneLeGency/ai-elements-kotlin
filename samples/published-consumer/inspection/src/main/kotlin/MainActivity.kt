package dev.ai.elements.samples.inspection

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.os.Bundle
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.ai.elements.core.chat.AgentTaskStatus
import dev.ai.elements.core.chat.InputResponse
import dev.ai.elements.core.model.FilePart
import dev.ai.elements.core.skills.SkillLibrary
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Public, synthetic meter cards. Rendering a thumbnail never opens the full-sized evidence. */
private fun meter(photo: Photo, width: Int): Bitmap {
    val image = Bitmap.createBitmap(width, width * 3 / 5, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(image)
    canvas.scale(width / 320f, width / 320f)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    canvas.drawColor(AndroidColor.rgb(29, 57, 64))
    paint.color = AndroidColor.rgb(184, 224, 187)
    canvas.drawRoundRect(16f, 48f, 304f, 142f, 10f, 10f, paint)
    paint.color = AndroidColor.WHITE
    paint.textSize = 24f
    canvas.drawText(if (photo == Photo.B) "K22" else "P17", 22f, 34f, paint)
    canvas.drawText(when (photo) {
        Photo.A -> "2026-03-02"
        Photo.B -> "2026-03-09"
        Photo.C -> "---- -- --"
    }, 22f, 174f, paint)
    paint.color = AndroidColor.rgb(18, 56, 44)
    paint.textSize = 56f
    canvas.drawText(if (photo == Photo.B) "8.1000" else "3.1250", 28f, 116f, paint)
    return image
}

private fun original(ref: Evidence): FilePart {
    val data = ByteArrayOutputStream()
    check(meter(ref.fixture, 960).compress(Bitmap.CompressFormat.PNG, 100, data))
    val uri = "data:image/png;base64," + Base64.encodeToString(data.toByteArray(), Base64.NO_WRAP)
    return FilePart(ref.id, "image/png", uri, "meter.png")
}

class InspectionApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences by lazy { getSharedPreferences("fixture", MODE_PRIVATE) }
    internal val session = MutableStateFlow<ReviewSession?>(null)
    internal val error = MutableStateFlow<Code?>(null)
    internal val busy = MutableStateFlow(false)

    override fun onCreate() {
        super.onCreate()
        open(new = false)
    }

    internal fun open(new: Boolean) = action {
        if (session.value?.tasks?.value?.any { it.isActive } == true) return@action false
        val previous = preferences.getString("case", null)
        val thread = if (new || previous == null) opaque() else previous
        val access = Access("fixture-only", thread) { original(it) }
        val next = ReviewSession(
            filesDir.resolve(thread), scope, access, SkillLibrary.assets(assets, "skills"),
            Reader { request ->
                // A deterministic model stub. A real host uses its approved vision client here.
                delay(350)
                Candidate(request.image.id, null, "8.1000", null)
            },
        )
        if (!preferences.edit().putString("case", thread).commit()) return@action false
        next.open()
        session.value = next
        true
    }

    internal fun action(block: suspend () -> Boolean) {
        if (!busy.compareAndSet(false, true)) return
        scope.launch {
            error.value = null
            try {
                if (!block()) error.value = Code.REJECTED
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                error.value = Code.STORAGE
            } finally {
                busy.value = false
            }
        }
    }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val host = application as InspectionApp
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xff006955), surface = Color(0xfff7f9f7))) {
                Surface(Modifier.fillMaxSize()) {
                    val session by host.session.collectAsState()
                    val error by host.error.collectAsState()
                    Column(Modifier.safeDrawingPadding().padding(horizontal = 20.dp)) {
                        Text("设备巡检", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.padding(top = 20.dp))
                        Text("离线演示 · 三张合成仪表图 · 模拟识别", style = MaterialTheme.typography.bodyMedium)
                        if (error != null) Text("操作未完成，请核对当前请求和授权。", color = MaterialTheme.colorScheme.error)
                        session?.let { key(it) { InspectionScreen(host, it) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun InspectionScreen(host: InspectionApp, session: ReviewSession) {
    val batch by session.inspection.collectAsState()
    val tasks by session.tasks.collectAsState()
    val busy by host.busy.collectAsState()
    val storageError by session.storageError.collectAsState()
    val task = tasks.singleOrNull() ?: return
    val input = task.input
    val b = batch.evidence(Photo.B)
    val c = batch.evidence(Photo.C)
    val issue = session.check(if (!batch.reviewed) Purpose.REVIEW else Purpose.CONFIRM)
    val scroll = rememberScrollState()
    Column(Modifier.verticalScroll(scroll).padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (ref in batch.refs) {
            val row = batch.rows.singleOrNull { it.evidence == ref.id }
            Card(Modifier.fillMaxWidth().testTag("photo-${ref.fixture}")) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Image(remember(ref.id) { meter(ref.fixture, 240).asImageBitmap() }, null, Modifier.width(104.dp))
                    Column {
                        Text("${ref.fixture}  ·  ${row?.device.orEmpty()}", style = MaterialTheme.typography.titleMedium)
                        Text(row?.reading ?: "数值待复核", Modifier.testTag("reading-${ref.fixture}"))
                        Text(row?.date ?: "日期待确认", style = MaterialTheme.typography.bodySmall)
                        Text("证据 ${ref.id.take(8)}", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        Text("任务 ${task.id.take(8)} · 第 ${task.attempts.size} 次执行 · 补读 ${batch.requests}/1",
            style = MaterialTheme.typography.labelLarge)
        if (batch.reviewed) Text("B 已复核，仅更新读数。", color = MaterialTheme.colorScheme.primary)
        for (group in batch.groups()) {
            val value = batch.answers[group.key] ?: continue
            Text("${group.title}  ${group.options[value]}", Modifier.testTag("resolved-${group.path}"))
        }
        when {
            storageError != null -> Text("存储异常，请停止操作并核对本批记录。")
            batch.submission == Submission.COMMITTED -> Text("巡检记录已保存（本机示例）", Modifier.testTag("committed"))
            batch.submission in setOf(Submission.STARTED, Submission.UNKNOWN) ->
                Text("提交结果不明，请核对原记录。不得重复提交。")
            batch.submission == Submission.DENIED -> Text("已拒绝保存，未提交。")
            issue != Code.OK -> Text(when (issue) {
                Code.NO_VISION -> "当前模型不支持图片，请重新选择。不会自动换服务。"
                Code.REVOKED -> "资料授权已撤销，请重新选择并授权。"
                Code.STALE_VERSION -> "资料版本已变化，请重新选择并核验。"
                Code.RESELECT -> "原件已失效，请重新选择。"
                else -> "当前账号或会话无法使用该资料，请重新选择。"
            })
            task.status == AgentTaskStatus.WAITING_INPUT && input != null -> key(input.id) {
                var picks by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
                Text("确认照片 C · ${c.id.take(8)}", style = MaterialTheme.typography.titleLarge)
                Text("这里只确认资料归属。保存时会另行询问。")
                for (group in batch.unresolved) {
                    Text(group.title, style = MaterialTheme.typography.titleMedium)
                    for ((code, label) in group.options) {
                        val selected = picks[group.key] == code
                        Row(Modifier.fillMaxWidth().testTag("choice-${group.path}-$code")
                            .selectable(selected, enabled = !busy, role = Role.RadioButton,
                                onClick = { picks = picks + (group.key to code) }),
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected, null)
                            Text(label, Modifier.padding(10.dp))
                        }
                    }
                }
                Button(onClick = { host.action {
                    session.answer(task, InputResponse.Accept(JsonObject(picks.mapValues { JsonPrimitive(it.value) })))
                } }, enabled = !busy && picks.size == batch.unresolved.size, modifier = Modifier.testTag("answer")) { Text("确认所选") }
                Row {
                    TextButton({ host.action { session.answer(task, InputResponse.Decline) } }, enabled = !busy, modifier = Modifier.testTag("decline")) { Text("拒绝回答") }
                    TextButton({ host.action { session.answer(task, InputResponse.Cancel) } }, enabled = !busy, modifier = Modifier.testTag("dismiss")) { Text("取消提问") }
                }
            }
            task.status == AgentTaskStatus.WAITING_APPROVAL -> {
                Text("是否保存已核验的巡检记录？", style = MaterialTheme.typography.titleMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button({ host.action { session.approve(task, true) } }, enabled = !busy, modifier = Modifier.testTag("approve")) { Text("批准保存") }
                    OutlinedButton({ host.action { session.approve(task, false) } }, enabled = !busy, modifier = Modifier.testTag("deny")) { Text("拒绝保存") }
                }
            }
            task.status == AgentTaskStatus.CANCELLED -> Text("任务已取消，未自动重试。", Modifier.testTag("cancelled"))
            !task.isActive && batch.uncertainRead -> Text("B 的补读未完成，请重新核验 B。已保留本次预算。")
            task.status == AgentTaskStatus.FAILED || task.status == AgentTaskStatus.INTERRUPTED -> {
                if (task.restartable && batch.reviewed && batch.unresolved.isNotEmpty()) {
                    Text("任务中断。已保留核验结果，继续时会生成新的问题。")
                    Button({ host.action { session.resume(task) } }, enabled = !busy, modifier = Modifier.testTag("resume")) { Text("继续未决问题") }
                } else Text("执行中断，请重新核验未完成项和写入状态。")
            }
            task.isActive -> Text("正在核验…")
            !batch.reviewed -> Button({ host.action { session.review(task, b.id) } }, enabled = !busy, modifier = Modifier.testTag("review")) {
                Text("仅复核 B 的读数")
            }
            batch.ready -> Button({ host.action { session.requestSave(task) } }, enabled = !busy, modifier = Modifier.testTag("request-save")) {
                Text("申请保存")
            }
            else -> {
                Text(when (batch.answerState) {
                    AnswerState.DECLINED -> "已拒绝回答"
                    AnswerState.DISMISSED -> "已取消提问"
                    else -> "仍有未确定的项目"
                })
                Button({ host.action { session.askAgain(task) } }, enabled = !busy, modifier = Modifier.testTag("ask-again")) { Text("仅确认未决项") }
            }
        }
        if (task.isActive) OutlinedButton({ host.action { session.cancel(task) } }, enabled = !busy, modifier = Modifier.testTag("stop")) { Text("取消任务") }
        else TextButton({ host.open(true) }, enabled = !busy, modifier = Modifier.testTag("new-batch")) { Text("新建演示批次") }
        Text("inspect-photos · ${batch.skillDigest?.take(12).orEmpty()} · ${batch.metrics.size} 条匿名统计",
            style = MaterialTheme.typography.bodySmall)
    }
}
