package com.yaopin.kucun.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.notify.ExpiryWorker
import com.yaopin.kucun.ui.expiryColor
import com.yaopin.kucun.ui.expiryLabel
import com.yaopin.kucun.ui.formatDay
import com.yaopin.kucun.ui.rememberApp
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpiryScreen(onBack: () -> Unit, onOpenProduct: (Long) -> Unit) {
    val app = rememberApp()
    val today = LocalDate.now().toEpochDay()
    val lots by remember { app.repo.dao.observeExpiringLots(today + ExpiryWorker.DAYS_180) }.collectAsState(initial = emptyList())
    val groups = listOf(
        "已过期" to lots.filter { it.expiryEpochDay < today },
        "3个月内到期" to lots.filter { it.expiryEpochDay in today..(today + ExpiryWorker.DAYS_90) },
        "6个月内到期" to lots.filter { it.expiryEpochDay > today + ExpiryWorker.DAYS_90 },
    ).filter { it.second.isNotEmpty() }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text("效期提醒") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回") } },
        )
    }) { pad ->
        LazyColumn(Modifier.padding(pad)) {
            if (groups.isEmpty()) item { Text("半年内没有到期的药品 👍", Modifier.padding(24.dp)) }
            groups.forEach { (title, list) ->
                item {
                    Text(
                        "$title（${list.size}）",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp),
                    )
                }
                items(list, key = { it.lotId }) { l ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onOpenProduct(l.productId) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(if (l.spec.isBlank()) l.name else "${l.name}（${l.spec}）", fontWeight = FontWeight.Medium)
                            Text(
                                "批号 ${l.batchNo.ifBlank { "—" }} · ${formatDay(l.expiryEpochDay)} · ${expiryLabel(l.expiryEpochDay)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = expiryColor(l.expiryEpochDay),
                            )
                        }
                        Text("${l.qtyRemaining} ${l.unit}")
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
