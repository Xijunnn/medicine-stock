package com.yaopin.kucun.bubble

import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.net.Uri
import android.view.Gravity
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.yaopin.kucun.App
import com.yaopin.kucun.ai.CatalogItem
import com.yaopin.kucun.ai.ClaudeExtractor
import com.yaopin.kucun.data.InsufficientStockException
import com.yaopin.kucun.data.OutLine
import com.yaopin.kucun.data.ProductStock
import com.yaopin.kucun.ui.AppTheme
import com.yaopin.kucun.ui.MainActivity
import com.yaopin.kucun.ui.loadImageForAi
import com.yaopin.kucun.ui.matches
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private class PanelLine(productId: Long?, val productText: String, qty: String) {
    var productId by mutableStateOf(productId)
    var qty by mutableStateOf(qty)
}

private sealed interface Stage {
    data object Loading : Stage
    data object Review : Stage
    data class Picking(val line: PanelLine) : Stage
    data class Done(val summary: String, val group: String) : Stage
}

/**
 * Confirmation panel drawn over WeChat. Shows what the AI read from the screenshots,
 * lets the user fix it, and records the stock-out without leaving the chat.
 */
class OverlayPanel(
    private val ctx: Context,
    private val wm: WindowManager,
    /** Hides the panel, takes another screenshot, and hands back the file (null on failure). */
    private val captureMore: (onDone: (File?) -> Unit) -> Unit,
    private val onClosed: () -> Unit,
) {
    private val app = ctx.applicationContext as App
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var owner: OverlayOwner? = null
    private var root: FrameLayout? = null
    private var aiJob: Job? = null

    private val images = mutableListOf<File>()
    private var stage by mutableStateOf<Stage>(Stage.Loading)
    private var error by mutableStateOf<String?>(null)
    private var aiNote by mutableStateOf("")
    private var customer by mutableStateOf("")
    private var products by mutableStateOf<List<ProductStock>>(emptyList())
    private val lines = mutableStateListOf<PanelLine>()
    private var saving by mutableStateOf(false)

    val isShowing get() = root != null

    fun start(first: File) {
        images.clear(); images += first
        show()
        runAi()
    }

    private fun layoutParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_DIM_BEHIND,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.BOTTOM
        dimAmount = 0.35f
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    }

    private fun show() {
        if (root != null) return
        val o = OverlayOwner().also { it.create() }
        val compose = ComposeView(ctx).apply { setContent { AppTheme { Panel() } } }
        val frame = object : FrameLayout(ctx) {
            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                if (event.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    if (stage is Stage.Picking) stage = Stage.Review else close()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }
        frame.setViewTreeLifecycleOwner(o)
        frame.setViewTreeSavedStateRegistryOwner(o)
        frame.setViewTreeViewModelStoreOwner(o)
        frame.addView(compose)
        wm.addView(frame, layoutParams())
        owner = o; root = frame
    }

    private fun hide() {
        root?.let { runCatching { wm.removeView(it) } }
        owner?.destroy()
        root = null; owner = null
    }

    fun close() {
        aiJob?.cancel()
        hide()
        scope.cancel()
        onClosed()
    }

    private fun runAi() {
        error = null
        stage = Stage.Loading
        aiJob?.cancel()
        aiJob = scope.launch {
            try {
                if (app.prefs.apiKey.isBlank()) throw Exception("请先在应用“设置”里填写 Claude API Key")
                products = app.repo.dao.productStock()
                val result = withContext(Dispatchers.IO) {
                    val imgs = images.mapNotNull { loadImageForAi(ctx, Uri.fromFile(it)) }
                    val catalog = products.map { CatalogItem(it.id, it.name, it.spec, it.unit, it.aliases, it.total) }
                    ClaudeExtractor(app.prefs.apiKey, app.prefs.model).extract("", imgs, catalog)
                }
                val ids = products.map { it.id }.toSet()
                lines.clear()
                result.items.forEach { lines += PanelLine(it.product_id.takeIf { id -> id in ids }, it.product_text, it.quantity.toString()) }
                if (result.customer.isNotBlank()) customer = result.customer
                aiNote = result.note
                if (result.items.isEmpty()) error = "没有识别到要出库的药品。可以再截一屏，或手动添加。"
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            }
            stage = Stage.Review
        }
    }

    private fun addScreen() {
        hide()
        captureMore { file ->
            show()
            if (file != null) { images += file; runAi() } else error = "截屏失败，请重试"
        }
    }

    private fun openInApp() {
        val intent = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putStringArrayListExtra(MainActivity.EXTRA_CAPTURE, ArrayList(images.map { Uri.fromFile(it).toString() }))
        close()
        ctx.startActivity(intent)
    }

    private fun save() {
        saving = true
        scope.launch {
            try {
                val byId = products.associateBy { it.id }
                val group = app.repo.stockOut(lines.map { OutLine(it.productId!!, it.qty.toInt()) }, customer, "悬浮识别")
                val summary = lines.joinToString("、") { "${byId[it.productId]?.name} ×${it.qty}" }
                stage = Stage.Done(summary, group)
                delay(6000)
                if (stage is Stage.Done) close()
            } catch (e: InsufficientStockException) {
                error = e.message
            } finally {
                saving = false
            }
        }
    }

    @Composable
    private fun Panel() {
        Column(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .padding(16.dp)
                .heightIn(max = 560.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (val s = stage) {
                Stage.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("AI 正在识别 ${images.size} 张截图…", Modifier.weight(1f))
                    TextButton(onClick = ::close) { Text("取消") }
                }
                Stage.Review -> Review()
                is Stage.Picking -> Picker(s.line)
                is Stage.Done -> {
                    Text("✅ 已出库", style = MaterialTheme.typography.titleMedium)
                    Text(s.summary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                val err = app.repo.safeUndo(s.group)
                                if (err == null) { stage = Stage.Review } else error = err
                            }
                        }) { Text("撤销") }
                        Button(onClick = ::close) { Text("关闭") }
                    }
                }
            }
        }
    }

    @Composable
    private fun ColumnScope.Review() {
        val byId = products.associateBy { it.id }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("确认出库", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            TextButton(onClick = ::openInApp) { Text("在应用中打开") }
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            if (aiNote.isNotBlank()) Text("AI 提示：$aiNote", style = MaterialTheme.typography.bodySmall)
            lines.forEach { line ->
                val p = line.productId?.let { byId[it] }
                val qty = line.qty.toIntOrNull() ?: 0
                Column {
                    if (line.productText.isNotBlank()) Text("聊天中：“${line.productText}”", style = MaterialTheme.typography.bodySmall)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            p?.displayName ?: "⚠ 未匹配，点此选择",
                            Modifier.weight(1f).clickable { stage = Stage.Picking(line) }.padding(vertical = 8.dp),
                            fontWeight = FontWeight.Medium,
                            color = if (p == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        )
                        OutlinedTextField(
                            line.qty, { line.qty = it.filter(Char::isDigit) }, singleLine = true,
                            label = { Text(p?.unit ?: "数量") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.width(84.dp),
                        )
                        IconButton(onClick = { lines.remove(line) }) { Icon(Icons.Default.Delete, "删除") }
                    }
                    if (p != null && qty > p.total) {
                        Text("库存不足：现有 ${p.total}${p.unit}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            OutlinedTextField(customer, { customer = it }, label = { Text("客户") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = ::addScreen) { Icon(Icons.Default.AddAPhoto, null); Spacer(Modifier.width(4.dp)); Text("再截一屏") }
            OutlinedButton(onClick = { val l = PanelLine(null, "", "1"); lines += l; stage = Stage.Picking(l) }) {
                Icon(Icons.Default.Add, null); Text("添加")
            }
        }
        val valid = lines.isNotEmpty() && lines.all { it.productId != null && (it.qty.toIntOrNull() ?: 0) > 0 }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = ::close, modifier = Modifier.weight(1f)) { Text("取消") }
            Button(onClick = ::save, enabled = valid && !saving, modifier = Modifier.weight(2f)) { Text("确认出库") }
        }
    }

    @Composable
    private fun Picker(line: PanelLine) {
        var q by remember { mutableStateOf(line.productText) }
        Text("选择商品", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text("名称 / 规格 / 别名") }, modifier = Modifier.fillMaxWidth())
        LazyColumn(Modifier.heightIn(max = 320.dp)) {
            items(products.filter { it.matches(q) }, key = { it.id }) { p ->
                Row(
                    Modifier.fillMaxWidth().clickable { line.productId = p.id; stage = Stage.Review }.padding(vertical = 10.dp),
                ) {
                    Text(p.displayName, Modifier.weight(1f))
                    Text("${p.total}${p.unit}")
                }
                HorizontalDivider()
            }
        }
        TextButton(onClick = {
            if (line.productId == null && line.productText.isBlank()) lines.remove(line)
            stage = Stage.Review
        }) { Text("返回") }
    }
}
