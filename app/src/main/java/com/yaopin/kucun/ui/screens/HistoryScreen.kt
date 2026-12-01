package com.yaopin.kucun.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.data.MovementRow
import com.yaopin.kucun.ui.formatTime
import com.yaopin.kucun.ui.rememberApp
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onBack: () -> Unit) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    val snack = remember { SnackbarHostState() }
    val rows by remember { app.repo.dao.observeRecentMovements(1000) }.collectAsState(initial = emptyList())
    var filter by remember { mutableStateOf<String?>(null) }
    var undoTarget by remember { mutableStateOf<List<MovementRow>?>(null) }

    // One card per save (order), newest first.
    val groups = rows.filter { filter == null || it.type == filter }
        .groupBy { it.orderGroup.ifBlank { "id-${it.id}" } }
        .values.toList()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("出入库记录") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
            )
        },
        snackbarHost = { SnackbarHost(snack) },
    ) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            item {
                Row(Modifier.padding(horizontal = 16.dp)) {
                    listOf(null to "全部", "OUT" to "出库", "IN" to "入库", "ADJ" to "调整").forEach { (k, label) ->
                        FilterChip(selected = filter == k, onClick = { filter = k }, label = { Text(label) }, modifier = Modifier.padding(end = 8.dp))
                    }
                }
            }
            if (groups.isEmpty()) item { Text("还没有记录", Modifier.padding(24.dp)) }
            items(groups, key = { it.first().orderGroup.ifBlank { "id-${it.first().id}" } }) { g ->
                Card(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Column(Modifier.padding(vertical = 4.dp)) {
                        Row(Modifier.fillMaxWidth().padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                formatTime(g.first().timestamp) + (g.first().customer.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { undoTarget = g }) { Text("撤销") }
                        }
                        g.forEach { MoveRow(it, showProduct = true) }
                    }
                }
            }
        }
    }

    undoTarget?.let { g ->
        AlertDialog(
            onDismissRequest = { undoTarget = null },
            title = { Text("撤销这条记录？") },
            text = { Text("库存会恢复到这次操作之前。\n" + g.joinToString("\n") { "${it.name} ${it.qty}${it.unit}" }) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch {
                        val err = app.repo.safeUndo(g.first().orderGroup)
                        undoTarget = null
                        snack.showSnackbar(err ?: "已撤销")
                    }
                }) { Text("撤销") }
            },
            dismissButton = { TextButton(onClick = { undoTarget = null }) { Text("取消") } },
        )
    }
}
