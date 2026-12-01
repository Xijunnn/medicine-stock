package com.yaopin.kucun.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.data.Lot
import com.yaopin.kucun.data.MovementRow
import com.yaopin.kucun.data.Product
import com.yaopin.kucun.ui.DateField
import com.yaopin.kucun.ui.expiryColor
import com.yaopin.kucun.ui.expiryLabel
import com.yaopin.kucun.ui.formatDay
import com.yaopin.kucun.ui.formatTime
import com.yaopin.kucun.ui.rememberApp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductDetailScreen(productId: Long, onBack: () -> Unit) {
    val app = rememberApp()
    val dao = app.repo.dao
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val product by remember { dao.observeProduct(productId) }.collectAsState(initial = null)
    val lots by remember { dao.observeLots(productId) }.collectAsState(initial = emptyList())
    val moves by remember { dao.observeProductMovements(productId) }.collectAsState(initial = emptyList())
    var editingProduct by remember { mutableStateOf(false) }
    var editingLot by remember { mutableStateOf<Lot?>(null) }
    var confirmArchive by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(product?.name ?: "") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
                actions = { IconButton(onClick = { editingProduct = true }) { Icon(Icons.Default.Edit, "编辑商品") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        val p = product ?: return@Scaffold
        val unit = p.unit
        val active = lots.filter { it.qtyRemaining > 0 }
        LazyColumn(Modifier.padding(pad)) {
            item {
                Card(Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("总库存 ${active.sumOf { it.qtyRemaining }} $unit", style = MaterialTheme.typography.headlineSmall)
                        if (p.spec.isNotBlank()) Text("规格：${p.spec}")
                        if (p.aliases.isNotBlank()) Text("别名：${p.aliases}")
                        if (p.note.isNotBlank()) Text("备注：${p.note}")
                    }
                }
            }
            item { SectionTitle("批次（出库时先出效期最近的）") }
            if (active.isEmpty()) item { Text("没有库存", Modifier.padding(horizontal = 16.dp)) }
            items(active, key = { it.id }) { l -> LotRow(l, unit) { editingLot = l } }
            val empty = lots.filter { it.qtyRemaining == 0 }
            if (empty.isNotEmpty()) {
                item { SectionTitle("已用完的批次") }
                items(empty, key = { it.id }) { l -> LotRow(l, unit) { editingLot = l } }
            }
            item { SectionTitle("出入库记录") }
            items(moves, key = { it.id }) { m -> MoveRow(m) }
            item {
                TextButton(onClick = { confirmArchive = true }, modifier = Modifier.padding(16.dp)) {
                    Text("停用此商品（从列表中隐藏）", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }

    if (editingProduct) product?.let { p ->
        EditProductDialog(p, onDismiss = { editingProduct = false }) { updated ->
            scope.launch { dao.updateProduct(updated); editingProduct = false }
        }
    }
    editingLot?.let { lot ->
        EditLotDialog(
            lot,
            onDismiss = { editingLot = null },
            onSave = { qty, batch, exp, reason ->
                scope.launch { app.repo.adjustLot(lot.id, qty, batch, exp, reason); editingLot = null }
            },
            onDelete = {
                scope.launch {
                    val err = app.repo.deleteLot(lot.id)
                    editingLot = null
                    if (err != null) snack.showSnackbar(err)
                }
            },
        )
    }
    if (confirmArchive) AlertDialog(
        onDismissRequest = { confirmArchive = false },
        title = { Text("停用商品？") },
        text = { Text("停用后不在库存列表和AI识别中出现，历史记录保留。以后用同名同规格入库会自动恢复。") },
        confirmButton = {
            TextButton(onClick = {
                scope.launch { product?.let { dao.updateProduct(it.copy(archived = true)) }; confirmArchive = false; onBack() }
            }) { Text("停用") }
        },
        dismissButton = { TextButton(onClick = { confirmArchive = false }) { Text("取消") } },
    )
}

@Composable
private fun SectionTitle(t: String) = Text(
    t, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
)

@Composable
private fun LotRow(l: Lot, unit: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("批号 ${l.batchNo.ifBlank { "—" }}", fontWeight = FontWeight.Medium)
            Text(
                "有效期 ${formatDay(l.expiryEpochDay)}（${expiryLabel(l.expiryEpochDay)}）",
                style = MaterialTheme.typography.bodySmall,
                color = expiryColor(l.expiryEpochDay),
            )
            Text("入库 ${formatTime(l.receivedAt)} · 入库数 ${l.qtyIn}", style = MaterialTheme.typography.bodySmall)
        }
        Text("${l.qtyRemaining} $unit", style = MaterialTheme.typography.titleMedium)
    }
    HorizontalDivider()
}

@Composable
fun MoveRow(m: MovementRow, showProduct: Boolean = false) {
    val (label, color) = when (m.type) {
        "IN" -> "入库 +${m.qty}" to MaterialTheme.colorScheme.primary
        "OUT" -> "出库 -${m.qty}" to MaterialTheme.colorScheme.error
        else -> "调整 ${if (m.qty > 0) "+" else ""}${m.qty}" to MaterialTheme.colorScheme.tertiary
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Column(Modifier.weight(1f)) {
            if (showProduct) Text(if (m.spec.isBlank()) m.name else "${m.name}（${m.spec}）")
            Text(
                buildString {
                    append(formatTime(m.timestamp))
                    if (m.customer.isNotBlank()) append(" · ${m.customer}")
                    if (m.batchNo != null) append(" · 批号 ${m.batchNo.ifBlank { "—" }}")
                    if (m.note.isNotBlank()) append(" · ${m.note}")
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text("$label ${m.unit}", color = color)
    }
}

@Composable
private fun EditProductDialog(p: Product, onDismiss: () -> Unit, onSave: (Product) -> Unit) {
    var name by remember { mutableStateOf(p.name) }
    var spec by remember { mutableStateOf(p.spec) }
    var unit by remember { mutableStateOf(p.unit) }
    var aliases by remember { mutableStateOf(p.aliases) }
    var note by remember { mutableStateOf(p.note) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑商品") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称") }, singleLine = true)
                OutlinedTextField(spec, { spec = it }, label = { Text("规格") }, singleLine = true)
                OutlinedTextField(unit, { unit = it }, label = { Text("单位") }, singleLine = true)
                OutlinedTextField(aliases, { aliases = it }, label = { Text("别名（逗号分隔）") })
                OutlinedTextField(note, { note = it }, label = { Text("备注") })
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onSave(p.copy(name = name.trim(), spec = spec.trim(), unit = unit.trim().ifBlank { "盒" }, aliases = aliases.trim(), note = note.trim()))
            }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
private fun EditLotDialog(
    lot: Lot,
    onDismiss: () -> Unit,
    onSave: (qty: Int, batch: String, expiry: Long, reason: String) -> Unit,
    onDelete: () -> Unit,
) {
    var qty by remember { mutableStateOf(lot.qtyRemaining.toString()) }
    var batch by remember { mutableStateOf(lot.batchNo) }
    var exp by remember { mutableStateOf(lot.expiryEpochDay) }
    var reason by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("修改批次") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    qty, { qty = it.filter(Char::isDigit) }, label = { Text("剩余数量") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                )
                OutlinedTextField(batch, { batch = it }, label = { Text("批号") }, singleLine = true)
                DateField("有效期", exp, { exp = it })
                OutlinedTextField(reason, { reason = it }, label = { Text("调整原因（如 盘点、破损）") }, singleLine = true)
                TextButton(onClick = onDelete) { Text("删除此批次（录错时用）", color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = qty.toIntOrNull() != null, onClick = { onSave(qty.toInt(), batch, exp, reason) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}
