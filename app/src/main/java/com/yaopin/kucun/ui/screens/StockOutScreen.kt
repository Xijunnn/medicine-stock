package com.yaopin.kucun.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.ai.CatalogItem
import com.yaopin.kucun.ai.ClaudeExtractor
import com.yaopin.kucun.data.Fefo
import com.yaopin.kucun.data.InsufficientStockException
import com.yaopin.kucun.data.OutLine
import com.yaopin.kucun.data.ProductStock
import com.yaopin.kucun.ui.NewProductDialog
import com.yaopin.kucun.ui.ProductPickerDialog
import com.yaopin.kucun.ui.ShareInbox
import com.yaopin.kucun.ui.formatDay
import com.yaopin.kucun.ui.loadImageForAi
import com.yaopin.kucun.ui.rememberApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private class DraftLine(productId: Long?, val productText: String, qty: String) {
    var productId by mutableStateOf(productId)
    var qty by mutableStateOf(qty)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockOutScreen(onOpenHistory: () -> Unit) {
    val app = rememberApp()
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val clipboard = LocalClipboardManager.current
    val products by remember { app.repo.dao.observeProductStock() }.collectAsState(initial = emptyList())
    val byId = products.associateBy { it.id }

    var chatText by rememberSaveable { mutableStateOf("") }
    val images = remember { mutableStateListOf<Uri>() }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var aiNote by remember { mutableStateOf("") }
    val lines = remember { mutableStateListOf<DraftLine>() }
    var customer by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var pickingFor by remember { mutableStateOf<DraftLine?>(null) }
    var creatingFor by remember { mutableStateOf<Pair<DraftLine, String>?>(null) }
    var saving by remember { mutableStateOf(false) }

    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(5)) { uris ->
        images.addAll(uris.filter { it !in images }.take(5 - images.size))
    }

    fun runAi() {
        error = null
        if (app.prefs.apiKey.isBlank()) { error = "请先在“设置”里填写 Claude API Key"; return }
        loading = true
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    val imgs = images.mapNotNull { loadImageForAi(ctx, it) }
                    val catalog = products.map { CatalogItem(it.id, it.name, it.spec, it.unit, it.aliases, it.total) }
                    ClaudeExtractor(app.prefs.apiKey, app.prefs.model).extract(chatText, imgs, catalog)
                }
                lines.clear()
                result.items.forEach { lines += DraftLine(it.product_id.takeIf { id -> id in byId }, it.product_text, it.quantity.toString()) }
                if (result.customer.isNotBlank()) customer = result.customer
                aiNote = result.note
                if (result.items.isEmpty()) error = "没有识别到要出库的药品，可以手动添加"
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                loading = false
            }
        }
    }

    // Content shared from WeChat or the gallery: fill in and start recognising right away.
    val shared by ShareInbox.pending.collectAsState()
    LaunchedEffect(shared, products.isNotEmpty()) {
        val s = shared ?: return@LaunchedEffect
        if (products.isEmpty()) return@LaunchedEffect
        ShareInbox.pending.value = null
        chatText = s.text
        images.clear(); images.addAll(s.images)
        lines.clear(); aiNote = ""
        if (app.prefs.apiKey.isNotBlank()) runAi()
    }

    fun reset() {
        chatText = ""; images.clear(); lines.clear(); customer = ""; note = ""; aiNote = ""; error = null
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("出库") },
                actions = { IconButton(onClick = onOpenHistory) { Icon(Icons.Default.History, "出入库记录") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("① 粘贴微信聊天内容，或选择聊天截图", style = MaterialTheme.typography.titleSmall)
            OutlinedTextField(
                value = chatText, onValueChange = { chatText = it },
                placeholder = { Text("在微信里长按消息 → 复制，再粘贴到这里。也可以在微信或相册里把截图“分享”到本应用。") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { clipboard.getText()?.let { chatText = if (chatText.isBlank()) it.text else chatText + "\n" + it.text } }) {
                    Icon(Icons.Default.ContentPaste, null); Spacer(Modifier.width(4.dp)); Text("粘贴")
                }
                OutlinedButton(
                    enabled = images.size < 5,
                    onClick = { pickImages.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                ) { Icon(Icons.Default.Image, null); Spacer(Modifier.width(4.dp)); Text("截图 ${images.size}/5") }
                if (chatText.isNotBlank() || images.isNotEmpty() || lines.isNotEmpty()) TextButton(onClick = ::reset) { Text("清空") }
            }
            if (images.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    images.forEach { uri -> Thumb(uri) { images.remove(uri) } }
                }
            }
            Button(
                onClick = ::runAi,
                enabled = !loading && (chatText.isNotBlank() || images.isNotEmpty()),
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (loading) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp)); Text("AI 识别中…")
                } else {
                    Icon(Icons.Default.AutoAwesome, null); Spacer(Modifier.width(8.dp)); Text("AI 识别")
                }
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }

            Text("② 确认出库内容", style = MaterialTheme.typography.titleSmall)
            if (aiNote.isNotBlank()) {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                    Text("AI 提示：$aiNote", Modifier.padding(12.dp))
                }
            }
            lines.forEach { line ->
                LineCard(
                    line = line,
                    product = line.productId?.let { byId[it] },
                    onPick = { pickingFor = line },
                    onRemove = { lines.remove(line) },
                )
            }
            OutlinedButton(onClick = { val l = DraftLine(null, "", "1"); lines += l; pickingFor = l }) {
                Icon(Icons.Default.Add, null); Spacer(Modifier.width(4.dp)); Text("手动添加药品")
            }
            OutlinedTextField(customer, { customer = it }, label = { Text("客户") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(note, { note = it }, label = { Text("备注（可不填）") }, modifier = Modifier.fillMaxWidth())

            val valid = lines.isNotEmpty() && lines.all { it.productId != null && (it.qty.toIntOrNull() ?: 0) > 0 }
            Button(
                enabled = valid && !saving,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                onClick = {
                    saving = true
                    scope.launch {
                        try {
                            val group = app.repo.stockOut(lines.map { OutLine(it.productId!!, it.qty.toInt()) }, customer, note)
                            val summary = lines.joinToString("、") { "${byId[it.productId]?.name} ×${it.qty}" }
                            reset()
                            val r = snack.showSnackbar("已出库：$summary", actionLabel = "撤销", duration = SnackbarDuration.Long)
                            if (r == SnackbarResult.ActionPerformed) {
                                app.repo.safeUndo(group)?.let { snack.showSnackbar(it) } ?: snack.showSnackbar("已撤销")
                            }
                        } catch (e: InsufficientStockException) {
                            error = e.message
                        } finally {
                            saving = false
                        }
                    }
                },
            ) { Text("确认出库", style = MaterialTheme.typography.titleMedium) }
            Spacer(Modifier.height(24.dp))
        }
    }

    pickingFor?.let { line ->
        ProductPickerDialog(
            products = products,
            initialQuery = line.productText,
            onPick = { line.productId = it.id; pickingFor = null },
            onCreate = { q -> creatingFor = line to q; pickingFor = null },
            onDismiss = {
                if (line.productId == null && line.productText.isBlank()) lines.remove(line)
                pickingFor = null
            },
        )
    }
    creatingFor?.let { (line, q) ->
        NewProductDialog(
            initialName = q,
            onSave = { n, s, u, a ->
                scope.launch { line.productId = app.repo.createProduct(n, s, u, a); creatingFor = null }
            },
            onDismiss = { creatingFor = null },
        )
    }
}

@Composable
private fun LineCard(line: DraftLine, product: ProductStock?, onPick: () -> Unit, onRemove: () -> Unit) {
    val app = rememberApp()
    val qty = line.qty.toIntOrNull() ?: 0
    // Preview which lots will be used (nearest expiry first).
    val plan by produceState<com.yaopin.kucun.data.FefoPlan?>(null, product?.id, qty, product?.total) {
        value = product?.let { Fefo.plan(app.repo.dao.availableLots(it.id), qty) }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (line.productText.isNotBlank()) {
                Text("聊天中：“${line.productText}”", style = MaterialTheme.typography.bodySmall)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onPick, modifier = Modifier.weight(1f)) {
                    Text(
                        product?.displayName ?: "⚠ 未匹配，点此选择商品",
                        fontWeight = FontWeight.Medium,
                        color = if (product == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    )
                }
                OutlinedTextField(
                    value = line.qty, onValueChange = { line.qty = it.filter(Char::isDigit) },
                    singleLine = true, label = { Text(product?.unit ?: "数量") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(90.dp),
                )
                IconButton(onClick = onRemove) { Icon(Icons.Default.Delete, "删除") }
            }
            if (product != null) {
                val p = plan
                when {
                    p == null -> {}
                    p.shortage > 0 -> Text(
                        "库存不足：现有 ${product.total}${product.unit}，还差 ${p.shortage}",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                    )
                    else -> Text(
                        "库存 ${product.total}${product.unit} → 出 " + p.picks.joinToString("，") { (lot, n) ->
                            "批号${lot.batchNo.ifBlank { "—" }}（${formatDay(lot.expiryEpochDay)}）×$n"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
private fun Thumb(uri: Uri, onRemove: () -> Unit) {
    val ctx = LocalContext.current
    val bmp by produceState<android.graphics.Bitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
                ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            }.getOrNull()
        }
    }
    Box {
        bmp?.let {
            Image(it.asImageBitmap(), null, Modifier.size(80.dp, 120.dp), contentScale = ContentScale.Crop)
        } ?: Box(Modifier.size(80.dp, 120.dp))
        IconButton(onClick = onRemove, modifier = Modifier.align(Alignment.TopEnd).size(28.dp)) {
            Icon(Icons.Default.Close, "移除", tint = MaterialTheme.colorScheme.error)
        }
    }
}
