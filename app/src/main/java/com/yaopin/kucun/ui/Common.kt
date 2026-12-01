package com.yaopin.kucun.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yaopin.kucun.App
import com.yaopin.kucun.ai.ImageInput
import com.yaopin.kucun.data.ProductStock
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

val Context.app: App get() = applicationContext as App

@Composable
fun rememberApp(): App = LocalContext.current.app

private val dateTimeFmt = DateTimeFormatter.ofPattern("MM-dd HH:mm")

fun formatDay(epochDay: Long): String = LocalDate.ofEpochDay(epochDay).toString()

fun formatTime(ms: Long): String =
    dateTimeFmt.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

fun daysLeft(epochDay: Long): Long = epochDay - LocalDate.now().toEpochDay()

fun expiryLabel(epochDay: Long): String {
    val d = daysLeft(epochDay)
    return when {
        d < 0 -> "已过期 ${-d} 天"
        d == 0L -> "今天到期"
        d < 31 -> "剩 $d 天"
        else -> "剩 ${d / 30} 个月"
    }
}

@Composable
fun expiryColor(epochDay: Long): Color {
    val d = daysLeft(epochDay)
    return when {
        d < 0 -> Color(0xFFB00020)
        d <= 91 -> Color(0xFFD84315)
        d <= 182 -> Color(0xFFF9A825)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
}

/** Matches name, spec, aliases; case-insensitive. */
fun ProductStock.matches(q: String): Boolean {
    if (q.isBlank()) return true
    val s = q.trim().lowercase()
    return name.lowercase().contains(s) || spec.lowercase().contains(s) || aliases.lowercase().contains(s)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateField(label: String, epochDay: Long?, onChange: (Long) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    var text by remember(epochDay) { mutableStateOf(epochDay?.let { formatDay(it) } ?: "") }
    OutlinedTextField(
        value = text,
        onValueChange = { v ->
            text = v
            com.yaopin.kucun.io.Csv.parseDate(v)?.let { onChange(it.toEpochDay()) }
        },
        label = { Text(label) },
        placeholder = { Text("2027-05-31 或 2027-05") },
        singleLine = true,
        trailingIcon = { IconButton(onClick = { open = true }) { Icon(Icons.Default.CalendarMonth, "选择日期") } },
        isError = text.isNotBlank() && com.yaopin.kucun.io.Csv.parseDate(text) == null,
        modifier = modifier,
    )
    if (open) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (epochDay ?: LocalDate.now().plusYears(2).toEpochDay()) * 86_400_000L,
        )
        DatePickerDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { ms ->
                        val day = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                        onChange(day); text = formatDay(day)
                    }
                    open = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("取消") } },
        ) { DatePicker(state = state) }
    }
}

/** Searchable product chooser. [onCreate] is offered when nothing fits. */
@Composable
fun ProductPickerDialog(
    products: List<ProductStock>,
    initialQuery: String = "",
    onPick: (ProductStock) -> Unit,
    onCreate: ((String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    var q by remember { mutableStateOf(initialQuery) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择商品") },
        text = {
            Column {
                OutlinedTextField(
                    value = q, onValueChange = { q = it }, singleLine = true,
                    leadingIcon = { Icon(Icons.Default.Search, null) },
                    placeholder = { Text("名称 / 规格 / 别名") },
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.padding(4.dp))
                val list = products.filter { it.matches(q) }
                LazyColumn(Modifier.heightIn(max = 400.dp)) {
                    if (onCreate != null) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().clickable { onCreate(q) }.padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Icon(Icons.Default.Add, null, tint = MaterialTheme.colorScheme.primary)
                                Spacer(Modifier.width(8.dp))
                                Text(if (q.isBlank()) "新建商品" else "新建商品“$q”", color = MaterialTheme.colorScheme.primary)
                            }
                            HorizontalDivider()
                        }
                    }
                    items(list, key = { it.id }) { p ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(p) }.padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Text(p.displayName, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("${p.total}${p.unit}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        HorizontalDivider()
                    }
                    if (list.isEmpty()) item { Text("没有匹配的商品", Modifier.padding(12.dp)) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

@Composable
fun NewProductDialog(
    initialName: String,
    onSave: (name: String, spec: String, unit: String, aliases: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(initialName) }
    var spec by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("盒") }
    var aliases by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建商品") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("名称 *") }, singleLine = true)
                OutlinedTextField(spec, { spec = it }, label = { Text("规格（如 0.25g×24粒）") }, singleLine = true)
                OutlinedTextField(unit, { unit = it }, label = { Text("单位") }, singleLine = true)
                OutlinedTextField(aliases, { aliases = it }, label = { Text("别名（逗号分隔，帮助AI识别）") })
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = { onSave(name, spec, unit, aliases) }) { Text("保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
    )
}

/** Loads an image, shrinking it so long chat screenshots stay readable but within API limits. */
fun loadImageForAi(context: Context, uri: Uri): ImageInput? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: return null
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= 1080 && bounds.outHeight / (sample * 2) >= 1) sample *= 2
    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
    val bmp = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    val scale = minOf(1f, 1080f / bmp.width, 7900f / bmp.height)
    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
    val out = ByteArrayOutputStream()
    scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
    return ImageInput(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP), "image/jpeg")
}
