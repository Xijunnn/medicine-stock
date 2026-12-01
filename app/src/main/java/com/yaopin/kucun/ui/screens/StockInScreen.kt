package com.yaopin.kucun.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.History
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.data.InLine
import com.yaopin.kucun.ui.DateField
import com.yaopin.kucun.ui.NewProductDialog
import com.yaopin.kucun.ui.ProductPickerDialog
import com.yaopin.kucun.ui.rememberApp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StockInScreen(onOpenHistory: () -> Unit) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val products by remember { app.repo.dao.observeProductStock() }.collectAsState(initial = emptyList())
    val recent by remember { app.repo.dao.observeRecentMovements(100) }.collectAsState(initial = emptyList())

    var productId by rememberSaveable { mutableStateOf<Long?>(null) }
    var batch by rememberSaveable { mutableStateOf("") }
    var expiry by rememberSaveable { mutableStateOf<Long?>(null) }
    var qty by rememberSaveable { mutableStateOf("") }
    var note by rememberSaveable { mutableStateOf("") }
    var picking by remember { mutableStateOf(false) }
    var creating by remember { mutableStateOf<String?>(null) }
    val product = products.firstOrNull { it.id == productId }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("入库") },
                actions = { IconButton(onClick = onOpenHistory) { Icon(Icons.Default.History, "出入库记录") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        Column(
            Modifier.padding(pad).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(onClick = { picking = true }, modifier = Modifier.fillMaxWidth()) {
                Text(product?.let { "${it.displayName}（现有 ${it.total}${it.unit}）" } ?: "选择商品 *")
            }
            OutlinedTextField(batch, { batch = it }, label = { Text("批号") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            DateField("有效期 *", expiry, { expiry = it }, Modifier.fillMaxWidth())
            OutlinedTextField(
                qty, { qty = it.filter(Char::isDigit) }, label = { Text("数量 *" + (product?.unit?.let { "（$it）" } ?: "")) },
                singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(note, { note = it }, label = { Text("备注（进货来源等）") }, modifier = Modifier.fillMaxWidth())
            Button(
                enabled = productId != null && expiry != null && (qty.toIntOrNull() ?: 0) > 0,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                onClick = {
                    scope.launch {
                        val group = app.repo.stockIn(listOf(InLine(productId!!, batch, expiry!!, qty.toInt(), note.trim())))
                        val name = product?.name
                        // Keep the product selected; batches of the same drug often arrive together.
                        batch = ""; qty = ""; note = ""; expiry = null
                        val r = snack.showSnackbar("已入库：$name", actionLabel = "撤销", duration = SnackbarDuration.Long)
                        if (r == SnackbarResult.ActionPerformed) {
                            app.repo.safeUndo(group)?.let { snack.showSnackbar(it) } ?: snack.showSnackbar("已撤销")
                        }
                    }
                },
            ) { Text("保存入库", style = MaterialTheme.typography.titleMedium) }
            Text("批量导入现有库存：设置 → CSV 导入", style = MaterialTheme.typography.bodySmall)

            val ins = recent.filter { it.type == "IN" }.take(20)
            if (ins.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Text("最近入库", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                ins.forEach { m -> MoveRow(m, showProduct = true); HorizontalDivider() }
            }
        }
    }

    if (picking) ProductPickerDialog(
        products = products,
        onPick = { productId = it.id; picking = false },
        onCreate = { q -> creating = q; picking = false },
        onDismiss = { picking = false },
    )
    creating?.let { q ->
        NewProductDialog(
            initialName = q,
            onSave = { n, s, u, a -> scope.launch { productId = app.repo.createProduct(n, s, u, a); creating = null } },
            onDismiss = { creating = null },
        )
    }
}
