package com.yaopin.kucun.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.BuildConfig
import com.yaopin.kucun.Prefs
import com.yaopin.kucun.bubble.BubbleService
import com.yaopin.kucun.io.Backup
import com.yaopin.kucun.io.Csv
import com.yaopin.kucun.notify.ExpiryWorker
import com.yaopin.kucun.ui.UpdateDialog
import com.yaopin.kucun.ui.rememberApp
import com.yaopin.kucun.update.UpdateInfo
import com.yaopin.kucun.update.Updater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen() {
    val app = rememberApp()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }

    var apiKey by remember { mutableStateOf(app.prefs.apiKey) }
    var model by remember { mutableStateOf(app.prefs.model) }
    var ghToken by remember { mutableStateOf(app.prefs.githubToken) }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }
    var checking by remember { mutableStateOf(false) }
    var importPreview by remember { mutableStateOf<Csv.ImportResult?>(null) }
    var restoreText by remember { mutableStateOf<String?>(null) }

    fun toast(msg: String) = scope.launch { snack.showSnackbar(msg) }

    suspend fun write(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }
    suspend fun read(uri: Uri): ByteArray = withContext(Dispatchers.IO) {
        ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
    }

    val saveTemplate = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { write(uri, Csv.template()); toast("模板已保存，用 Excel/WPS 填写后再导入") }
    }
    val openCsv = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            runCatching { Csv.parseImport(Csv.decode(read(uri))) }
                .onSuccess { importPreview = it }
                .onFailure { toast("读取失败：${it.message}") }
        }
    }
    val exportStock = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { write(uri, Backup.stockCsv(app.repo)); toast("库存已导出") }
    }
    val exportMoves = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { write(uri, Backup.movementsCsv(app.repo)); toast("出入库记录已导出") }
    }
    val backup = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { write(uri, Backup.export(app.repo)); toast("备份完成") }
    }
    val restore = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch { restoreText = String(read(uri), Charsets.UTF_8) }
    }

    Scaffold(topBar = { TopAppBar(title = { Text("设置") }) }, snackbarHost = { SnackbarHost(snack) }) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Section("AI 识别（Claude）") {
                OutlinedTextField(
                    apiKey, { apiKey = it }, label = { Text("Claude API Key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text("模型", style = MaterialTheme.typography.labelLarge)
                Prefs.MODELS.forEach { (id, label) ->
                    Row(
                        Modifier.fillMaxWidth().selectable(selected = model == id, onClick = { model = id }),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = model == id, onClick = { model = id })
                        Text(label)
                    }
                }
                Button(onClick = {
                    app.prefs.apiKey = apiKey; app.prefs.model = model
                    toast("已保存")
                }) { Text("保存") }
            }

            BubbleSection()

            Section("CSV 导入 / 导出") {
                Text("第一次使用：先下载模板，用 Excel 或 WPS 填好现有库存（每个批次一行），再导入。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { saveTemplate.launch("库存导入模板.csv") }, Modifier.fillMaxWidth()) { Text("下载导入模板") }
                OutlinedButton(onClick = { openCsv.launch(arrayOf("text/*", "application/vnd.ms-excel", "application/octet-stream")) }, Modifier.fillMaxWidth()) { Text("导入 CSV") }
                OutlinedButton(onClick = { exportStock.launch("库存_${LocalDate.now()}.csv") }, Modifier.fillMaxWidth()) { Text("导出当前库存") }
                OutlinedButton(onClick = { exportMoves.launch("出入库记录_${LocalDate.now()}.csv") }, Modifier.fillMaxWidth()) { Text("导出出入库记录") }
            }

            Section("备份") {
                Text("数据只保存在这台手机上。建议每周备份一次，保存到网盘或发给自己。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { backup.launch("药品库存备份_${LocalDate.now()}.json") }, Modifier.fillMaxWidth()) { Text("备份全部数据") }
                OutlinedButton(onClick = { restore.launch(arrayOf("application/json", "application/octet-stream", "text/*")) }, Modifier.fillMaxWidth()) { Text("从备份恢复") }
            }

            Section("效期提醒") {
                Text("有效期剩 6 个月和 3 个月时各提醒一次。", style = MaterialTheme.typography.bodySmall)
                Text("vivo 手机请在 设置 → 电池 → 后台耗电管理 里把本应用设为“允许后台高耗电”，否则提醒可能收不到。", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { ExpiryWorker.runNow(ctx); toast("已检查，有到期药品会发通知") }, Modifier.fillMaxWidth()) { Text("立即检查") }
                OutlinedButton(onClick = {
                    ctx.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                    )
                }, Modifier.fillMaxWidth()) { Text("打开应用权限设置") }
            }

            Section("更新") {
                Text("当前版本 ${BuildConfig.VERSION_NAME}")
                OutlinedTextField(
                    ghToken, { ghToken = it }, label = { Text("GitHub 令牌（仓库公开时不用填）") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                )
                Button(enabled = !checking, onClick = {
                    app.prefs.githubToken = ghToken
                    checking = true
                    scope.launch {
                        runCatching { Updater(app, ghToken).check() }
                            .onSuccess { if (it == null) toast("已经是最新版本") else update = it }
                            .onFailure { toast(it.message ?: "检查失败") }
                        checking = false
                    }
                }) { Text(if (checking) "检查中…" else "检查更新") }
            }
        }
    }

    update?.let { UpdateDialog(it) { update = null } }

    importPreview?.let { r ->
        AlertDialog(
            onDismissRequest = { importPreview = null },
            title = { Text("导入预览") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text("可导入 ${r.rows.size} 行，共 ${r.rows.sumOf { it.qty }} 件。相同名称+规格的商品会合并，每行作为一个新批次入库。")
                    if (r.errors.isNotEmpty()) {
                        Text("以下 ${r.errors.size} 行有问题，会被跳过：", color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 8.dp))
                        r.errors.take(30).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = r.rows.isNotEmpty(), onClick = {
                    scope.launch {
                        val n = app.repo.importRows(r.rows)
                        importPreview = null
                        toast("已导入 $n 个批次")
                        ExpiryWorker.runNow(ctx)
                    }
                }) { Text("导入") }
            },
            dismissButton = { TextButton(onClick = { importPreview = null }) { Text("取消") } },
        )
    }

    restoreText?.let { text ->
        AlertDialog(
            onDismissRequest = { restoreText = null },
            title = { Text("从备份恢复？") },
            text = { Text("现在手机上的所有数据会被备份文件里的数据替换。") },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        runCatching { Backup.restore(app.repo, text) }
                            .onSuccess { toast("已恢复：${it.products.size} 种商品，${it.lots.size} 个批次") }
                            .onFailure { toast("恢复失败：文件格式不对") }
                        restoreText = null
                    }
                }) { Text("恢复", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { restoreText = null }) { Text("取消") } },
        )
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

private val BUBBLE_GUIDE = """
1. 开启悬浮识别
   设置 → 快捷与辅助 → 无障碍 → 找到“药品库存 悬浮识别” → 开启。
   （也可以点上面的“去开启”按钮直接跳过去）

2. 如果开关是灰色、或提示“受限制的设置”
   设置 → 应用与权限 → 应用管理 → 药品库存 → 右上角“⋮” → “允许受限制的设置”，然后回到第 1 步再开。

3. 防止被系统关掉（vivo 很重要）
   · 设置 → 电池 → 后台耗电管理 → 药品库存 → 选“允许后台高耗电”
   · 打开最近任务，把“药品库存”卡片往下拉（或点小锁）锁定
   如果按钮消失了，回到无障碍里关掉再打开即可。

4. 使用方法
   · 打开微信和客户的聊天，右边会出现一个绿色圆形按钮（可以拖动位置）
   · 点一下，AI 会识别当前屏幕上的订单
   · 在弹出的面板里确认药品和数量，点“确认出库”
   · 聊天一屏放不下时，点“再截一屏”，往上翻聊天后会再截一张一起识别
""".trimIndent()

@Composable
private fun BubbleSection() {
    val app = rememberApp()
    val ctx = LocalContext.current
    val enabled by androidx.compose.runtime.produceState(BubbleService.isEnabled(ctx)) {
        while (true) { value = BubbleService.isEnabled(ctx); kotlinx.coroutines.delay(1000) }
    }
    var show by remember { mutableStateOf(app.prefs.bubbleEnabled) }
    var wechatOnly by remember { mutableStateOf(app.prefs.bubbleWeChatOnly) }
    var guide by remember { mutableStateOf(false) }
    Section("悬浮识别（在微信里一键出库）") {
        Text(
            if (enabled) "✅ 已开启" else "❌ 未开启：需要在系统“无障碍”里开启",
            color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        if (android.os.Build.VERSION.SDK_INT < 30) Text("此功能需要 Android 11 以上", color = MaterialTheme.colorScheme.error)
        Button(onClick = {
            ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, Modifier.fillMaxWidth()) { Text(if (enabled) "打开无障碍设置" else "去开启") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("显示悬浮按钮", Modifier.weight(1f))
            androidx.compose.material3.Switch(show, { show = it; app.prefs.bubbleEnabled = it })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("只在微信里显示", Modifier.weight(1f))
            androidx.compose.material3.Switch(wechatOnly, { wechatOnly = it; app.prefs.bubbleWeChatOnly = it })
        }
        Text("开关改动会在切换一次应用后生效。只有点按钮时才会截屏。", style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { guide = !guide }) { Text(if (guide) "收起设置教程" else "查看设置教程（vivo）") }
        if (guide) Text(BUBBLE_GUIDE, style = MaterialTheme.typography.bodySmall)
    }
}
