package com.yaopin.kucun.data

import android.content.Context
import androidx.room.withTransaction
import java.util.UUID

class InsufficientStockException(val productName: String, val shortage: Int) :
    Exception("$productName 库存不足，还差 $shortage")

data class OutLine(val productId: Long, val qty: Int)

data class InLine(
    val productId: Long,
    val batchNo: String,
    val expiryEpochDay: Long,
    val qty: Int,
    val note: String = "",
)

class Repository(context: Context) {
    val db = AppDatabase.get(context)
    val dao = db.dao()

    suspend fun createProduct(name: String, spec: String, unit: String, aliases: String = "", note: String = ""): Long =
        dao.insertProduct(Product(name = name.trim(), spec = spec.trim(), unit = unit.trim().ifBlank { "盒" }, aliases = aliases.trim(), note = note))

    /** Finds a product by exact name + spec, creating it if needed. */
    suspend fun findOrCreateProduct(name: String, spec: String, unit: String, aliases: String = ""): Long {
        val existing = dao.findProduct(name.trim(), spec.trim())
        if (existing != null) {
            if (existing.archived) dao.updateProduct(existing.copy(archived = false))
            return existing.id
        }
        return createProduct(name, spec, unit, aliases)
    }

    suspend fun stockIn(lines: List<InLine>, timestamp: Long = System.currentTimeMillis()): String {
        val group = UUID.randomUUID().toString()
        db.withTransaction {
            for (l in lines) {
                require(l.qty > 0) { "数量必须大于0" }
                val lotId = dao.insertLot(
                    Lot(
                        productId = l.productId,
                        batchNo = l.batchNo.trim(),
                        expiryEpochDay = l.expiryEpochDay,
                        qtyIn = l.qty,
                        qtyRemaining = l.qty,
                        receivedAt = timestamp,
                        note = l.note,
                    )
                )
                dao.insertMovement(
                    Movement(
                        productId = l.productId, lotId = lotId, type = MovementType.IN,
                        qty = l.qty, note = l.note, orderGroup = group, timestamp = timestamp,
                    )
                )
            }
        }
        return group
    }

    /** Deducts stock nearest-expiry first. Throws [InsufficientStockException] and changes nothing if short. */
    suspend fun stockOut(lines: List<OutLine>, customer: String, note: String): String {
        val group = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.withTransaction {
            // Merge duplicate product lines so the shortage check is correct.
            val merged = lines.filter { it.qty > 0 }.groupBy { it.productId }.mapValues { e -> e.value.sumOf { it.qty } }
            for ((productId, qty) in merged) {
                val plan = Fefo.plan(dao.availableLots(productId), qty)
                if (plan.shortage > 0) {
                    val p = dao.getProduct(productId)
                    throw InsufficientStockException(p?.displayName ?: "#$productId", plan.shortage)
                }
                for ((lot, take) in plan.picks) {
                    dao.updateLot(lot.copy(qtyRemaining = lot.qtyRemaining - take))
                    dao.insertMovement(
                        Movement(
                            productId = productId, lotId = lot.id, type = MovementType.OUT, qty = take,
                            customer = customer.trim(), note = note.trim(), orderGroup = group, timestamp = now,
                        )
                    )
                }
            }
        }
        return group
    }

    /** Sets a lot's remaining quantity, recording the difference as an adjustment. */
    suspend fun adjustLot(lotId: Long, newRemaining: Int, newBatchNo: String, newExpiry: Long, reason: String) {
        db.withTransaction {
            val lot = dao.getLot(lotId) ?: return@withTransaction
            val delta = newRemaining - lot.qtyRemaining
            val expiryChanged = newExpiry != lot.expiryEpochDay
            dao.updateLot(
                lot.copy(
                    qtyRemaining = newRemaining,
                    batchNo = newBatchNo.trim(),
                    expiryEpochDay = newExpiry,
                    notified180 = if (expiryChanged) false else lot.notified180,
                    notified90 = if (expiryChanged) false else lot.notified90,
                )
            )
            if (delta != 0) {
                dao.insertMovement(
                    Movement(
                        productId = lot.productId, lotId = lot.id, type = MovementType.ADJUST,
                        qty = delta, note = reason.ifBlank { "盘点调整" }, orderGroup = UUID.randomUUID().toString(),
                    )
                )
            }
        }
    }

    /**
     * Undoes every movement saved together with [group].
     * Returns an error message, or null on success.
     */
    private suspend fun undoGroup(group: String): String? {
        var error: String? = null
        db.withTransaction {
            val moves = dao.movementsInGroup(group)
            for (m in moves) {
                val lot = m.lotId?.let { dao.getLot(it) }
                when (m.type) {
                    MovementType.OUT -> if (lot != null) dao.updateLot(lot.copy(qtyRemaining = lot.qtyRemaining + m.qty))
                    MovementType.ADJUST -> if (lot != null) dao.updateLot(lot.copy(qtyRemaining = maxOf(0, lot.qtyRemaining - m.qty)))
                    MovementType.IN -> if (lot != null) {
                        if (dao.nonInMovementCount(lot.id) > 0) {
                            error = "该批次已有出库记录，不能撤销入库。请在商品详情里调整数量。"
                            throw UndoAbort()
                        }
                        dao.deleteLot(lot.id)
                    }
                }
            }
            dao.deleteGroup(group)
        }
        return error
    }

    suspend fun deleteLot(lotId: Long): String? {
        if (dao.nonInMovementCount(lotId) > 0) return "该批次已有出库或调整记录，不能删除。可把数量调整为0。"
        db.withTransaction {
            dao.allMovements().filter { it.lotId == lotId }.forEach { dao.deleteMovement(it.id) }
            dao.deleteLot(lotId)
        }
        return null
    }

    /** Imports rows from the CSV template: creates missing products, adds each row as a lot. */
    suspend fun importRows(rows: List<com.yaopin.kucun.io.Csv.ImportRow>): Int {
        var lots = 0
        val group = UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        db.withTransaction {
            for (r in rows) {
                val pid = findOrCreateProduct(r.name, r.spec, r.unit, r.aliases)
                if (r.aliases.isNotBlank()) {
                    dao.getProduct(pid)?.let { p -> if (p.aliases.isBlank()) dao.updateProduct(p.copy(aliases = r.aliases)) }
                }
                if (r.qty <= 0 || r.expiry == null) continue
                val lotId = dao.insertLot(
                    Lot(productId = pid, batchNo = r.batchNo, expiryEpochDay = r.expiry.toEpochDay(), qtyIn = r.qty, qtyRemaining = r.qty, receivedAt = now)
                )
                dao.insertMovement(
                    Movement(productId = pid, lotId = lotId, type = MovementType.IN, qty = r.qty, note = "CSV导入", orderGroup = group, timestamp = now)
                )
                lots++
            }
        }
        return lots
    }

    private class UndoAbort : RuntimeException()

    suspend fun safeUndo(group: String): String? = if (group.isBlank()) "这条记录不能撤销" else try {
        undoGroup(group)
    } catch (_: UndoAbort) {
        "该批次已有出库记录，不能撤销入库。请在商品详情里调整数量。"
    }
}
