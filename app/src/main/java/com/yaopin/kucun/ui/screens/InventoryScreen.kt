package com.yaopin.kucun.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.notify.ExpiryWorker
import com.yaopin.kucun.ui.NewProductDialog
import com.yaopin.kucun.ui.expiryColor
import com.yaopin.kucun.ui.expiryLabel
import com.yaopin.kucun.ui.matches
import com.yaopin.kucun.ui.rememberApp
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryScreen(onOpenProduct: (Long) -> Unit, onOpenExpiry: () -> Unit, onOpenHistory: () -> Unit) {
    val app = rememberApp()
    val scope = rememberCoroutineScope()
    val products by remember { app.repo.dao.observeProductStock() }.collectAsState(initial = null)
    val today = LocalDate.now().toEpochDay()
    val expiring by remember { app.repo.dao.observeExpiringLots(today + ExpiryWorker.DAYS_180) }.collectAsState(initial = emptyList())
    var query by rememberSaveable { mutableStateOf("") }
    var inStockOnly by rememberSaveable { mutableStateOf(false) }
    var creating by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("药品库存") },
                actions = { IconButton(onClick = onOpenHistory) { Icon(Icons.Default.History, "出入库记录") } },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = { creating = true }) { Icon(Icons.Default.Add, "新建商品") }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            if (expiring.isNotEmpty()) {
                val expired = expiring.count { it.expiryEpochDay < today }
                val in3 = expiring.count { it.expiryEpochDay in today..(today + ExpiryWorker.DAYS_90) }
                Card(
                    onClick = onOpenExpiry,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Warning, null)
                        Text(
                            buildString {
                                if (expired > 0) append("已过期 $expired 批 · ")
                                append("3个月内到期 $in3 批 · 半年内共 ${expiring.size} 批")
                            },
                            Modifier.padding(start = 8.dp),
                        )
                    }
                }
            }
            OutlinedTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                leadingIcon = { Icon(Icons.Default.Search, null) },
                placeholder = { Text("搜索名称 / 规格 / 别名") },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            )
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = inStockOnly, onClick = { inStockOnly = !inStockOnly }, label = { Text("只看有库存") })
            }
            val list = products?.filter { it.matches(query) && (!inStockOnly || it.total > 0) }
            when {
                list == null -> {}
                products!!.isEmpty() -> Text(
                    "还没有商品。点右下角“+”新建，或在“设置”里用 CSV 批量导入。",
                    Modifier.padding(24.dp),
                )
                else -> LazyColumn(contentPadding = PaddingValues(bottom = 88.dp)) {
                    item {
                        Text(
                            "共 ${list.size} 种商品",
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                    }
                    items(list, key = { it.id }) { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onOpenProduct(p.id) }.padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(p.name, fontWeight = FontWeight.Medium)
                                if (p.spec.isNotBlank()) Text(p.spec, style = MaterialTheme.typography.bodySmall)
                                p.nearestExpiry?.let {
                                    Text(
                                        "最近效期 ${com.yaopin.kucun.ui.formatDay(it)}（${expiryLabel(it)}）",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = expiryColor(it),
                                    )
                                }
                            }
                            Text(
                                "${p.total} ${p.unit}",
                                style = MaterialTheme.typography.titleMedium,
                                color = if (p.total == 0) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }

    if (creating) {
        NewProductDialog(
            initialName = query,
            onSave = { n, s, u, a ->
                scope.launch {
                    val id = app.repo.createProduct(n, s, u, a)
                    creating = false
                    onOpenProduct(id)
                }
            },
            onDismiss = { creating = false },
        )
    }
}
