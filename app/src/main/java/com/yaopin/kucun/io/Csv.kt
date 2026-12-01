package com.yaopin.kucun.io

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.time.LocalDate
import java.time.format.DateTimeFormatter

object Csv {
    val TEMPLATE_HEADER = listOf("商品名称", "规格", "单位", "批号", "有效期", "数量", "别名")

    fun template(): String = buildString {
        append('﻿') // BOM so Excel/WPS open it as UTF-8
        appendLine(TEMPLATE_HEADER.joinToString(","))
        appendLine("阿莫西林胶囊,0.25g×24粒,盒,A20250601,2027-05-31,20,阿莫西林")
        appendLine("布洛芬缓释胶囊,0.3g×20粒,盒,B240312,2026-12-31,15,芬必得")
    }

    /** Decodes UTF-8 (with or without BOM); falls back to GBK, which Excel uses on Chinese Windows. */
    fun decode(bytes: ByteArray): String {
        val utf8 = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = try {
            utf8.decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            String(bytes, Charset.forName("GBK"))
        }
        return text.removePrefix("﻿")
    }

    /** RFC 4180-ish parser: quotes, escaped quotes, commas and newlines inside quotes. */
    fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else inQuotes = false
                } else field.append(c)
            } else when (c) {
                '"' -> inQuotes = true
                ',', '\t' -> { row.add(field.toString().trim()); field.clear() }
                '\r' -> {}
                '\n' -> { row.add(field.toString().trim()); field.clear(); rows.add(row); row = mutableListOf() }
                else -> field.append(c)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row.add(field.toString().trim()); rows.add(row) }
        return rows.filter { r -> r.any { it.isNotBlank() } }
    }

    fun escape(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    private val dateFormats = listOf("yyyy-MM-dd", "yyyy/MM/dd", "yyyy.MM.dd", "yyyyMMdd", "yyyy-M-d", "yyyy/M/d", "yyyy.M.d")
        .map { DateTimeFormatter.ofPattern(it) }
    private val monthFormats = listOf(Regex("""^(\d{4})[-/.](\d{1,2})$"""), Regex("""^(\d{4})年(\d{1,2})月$"""))

    /** Accepts common date spellings. A month-only expiry means the last day of that month. */
    fun parseDate(raw: String): LocalDate? {
        val s = raw.trim().replace("日", "")
        Regex("""^(\d{4})年(\d{1,2})月(\d{1,2})$""").find(s)?.let { m ->
            return runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull()
        }
        for (f in dateFormats) runCatching { return LocalDate.parse(s, f) }
        for (r in monthFormats) r.find(s)?.let { m ->
            return runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), 1).plusMonths(1).minusDays(1)
            }.getOrNull()
        }
        return null
    }

    data class ImportRow(
        val line: Int,
        val name: String,
        val spec: String,
        val unit: String,
        val batchNo: String,
        val expiry: LocalDate?,
        val qty: Int,
        val aliases: String,
    )

    data class ImportResult(val rows: List<ImportRow>, val errors: List<String>)

    /** Parses the template format. Columns are matched by header name, so order can vary. */
    fun parseImport(text: String): ImportResult {
        val table = parse(text)
        if (table.isEmpty()) return ImportResult(emptyList(), listOf("文件是空的"))
        val header = table.first().map { it.trim() }
        fun col(vararg names: String) = header.indexOfFirst { h -> names.any { h.contains(it) } }
        val cName = col("商品名称", "名称", "药品", "品名")
        val cSpec = col("规格")
        val cUnit = col("单位")
        val cBatch = col("批号")
        val cExp = col("有效期", "效期", "到期")
        val cQty = col("数量", "库存")
        val cAlias = col("别名")
        if (cName < 0 || cQty < 0 || cExp < 0) {
            return ImportResult(emptyList(), listOf("表头必须包含：商品名称、有效期、数量（请使用模板）"))
        }
        val rows = mutableListOf<ImportRow>()
        val errors = mutableListOf<String>()
        table.drop(1).forEachIndexed { idx, r ->
            val line = idx + 2
            fun get(c: Int) = if (c in r.indices) r[c].trim() else ""
            val name = get(cName)
            if (name.isBlank()) { errors += "第${line}行：缺少商品名称"; return@forEachIndexed }
            val qty = get(cQty).toDoubleOrNull()?.toInt()
            if (qty == null || qty < 0) { errors += "第${line}行：数量“${get(cQty)}”无效"; return@forEachIndexed }
            val expRaw = get(cExp)
            val exp = parseDate(expRaw)
            if (exp == null) { errors += "第${line}行：有效期“$expRaw”无法识别（例：2027-05-31）"; return@forEachIndexed }
            rows += ImportRow(line, name, get(cSpec), get(cUnit).ifBlank { "盒" }, get(cBatch), exp, qty, get(cAlias))
        }
        return ImportResult(rows, errors)
    }
}
