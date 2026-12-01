package com.yaopin.kucun.io

import androidx.room.withTransaction
import com.yaopin.kucun.data.Lot
import com.yaopin.kucun.data.Movement
import com.yaopin.kucun.data.Product
import com.yaopin.kucun.data.Repository
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Serializable
data class BackupData(
    val version: Int = 1,
    val exportedAt: Long,
    val products: List<Product>,
    val lots: List<Lot>,
    val movements: List<Movement>,
)

object Backup {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    suspend fun export(repo: Repository): String {
        val d = repo.dao
        return json.encodeToString(
            BackupData.serializer(),
            BackupData(exportedAt = System.currentTimeMillis(), products = d.allProducts(), lots = d.allLots(), movements = d.allMovements()),
        )
    }

    /** Replaces all data with the backup. */
    suspend fun restore(repo: Repository, text: String): BackupData {
        val data = json.decodeFromString(BackupData.serializer(), text)
        val d = repo.dao
        repo.db.withTransaction {
            d.clearMovements(); d.clearLots(); d.clearProducts()
            d.insertProducts(data.products)
            d.insertLots(data.lots)
            d.insertMovements(data.movements)
        }
        return data
    }

    /** Current stock per lot, in the import template format (can be re-imported elsewhere). */
    suspend fun stockCsv(repo: Repository): String {
        val products = repo.dao.allProducts().associateBy { it.id }
        return buildString {
            append('﻿')
            appendLine(Csv.TEMPLATE_HEADER.joinToString(","))
            repo.dao.allLots().filter { it.qtyRemaining > 0 }.sortedWith(compareBy({ products[it.productId]?.name }, { it.expiryEpochDay })).forEach { l ->
                val p = products[l.productId] ?: return@forEach
                appendLine(
                    listOf(p.name, p.spec, p.unit, l.batchNo, LocalDate.ofEpochDay(l.expiryEpochDay).toString(), l.qtyRemaining.toString(), p.aliases)
                        .joinToString(",") { Csv.escape(it) }
                )
            }
        }
    }

    /** Every stock movement, for spreadsheets. */
    suspend fun movementsCsv(repo: Repository): String {
        val products = repo.dao.allProducts().associateBy { it.id }
        val lots = repo.dao.allLots().associateBy { it.id }
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())
        return buildString {
            append('﻿')
            appendLine("时间,类型,商品名称,规格,数量,单位,客户,批号,有效期,备注")
            repo.dao.allMovements().sortedBy { it.timestamp }.forEach { m ->
                val p = products[m.productId]
                val l = m.lotId?.let { lots[it] }
                val type = when (m.type) { "IN" -> "入库"; "OUT" -> "出库"; else -> "调整" }
                appendLine(
                    listOf(
                        fmt.format(Instant.ofEpochMilli(m.timestamp)), type, p?.name.orEmpty(), p?.spec.orEmpty(),
                        m.qty.toString(), p?.unit.orEmpty(), m.customer, l?.batchNo.orEmpty(),
                        l?.let { LocalDate.ofEpochDay(it.expiryEpochDay).toString() }.orEmpty(), m.note,
                    ).joinToString(",") { Csv.escape(it) }
                )
            }
        }
    }
}
