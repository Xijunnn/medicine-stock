package com.yaopin.kucun.data

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.Serializable

@Serializable
@Entity(tableName = "products", indices = [Index("name")])
data class Product(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** 规格, e.g. "0.25g×24粒" */
    val spec: String = "",
    /** 单位, e.g. 盒 / 瓶 */
    val unit: String = "盒",
    /** 别名, comma separated; helps the AI match chat wording */
    val aliases: String = "",
    val note: String = "",
    val archived: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
) {
    val displayName: String get() = if (spec.isBlank()) name else "$name（$spec）"
}

@Serializable
@Entity(
    tableName = "lots",
    foreignKeys = [ForeignKey(
        entity = Product::class,
        parentColumns = ["id"],
        childColumns = ["productId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("productId"), Index("expiryEpochDay")],
)
data class Lot(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long,
    /** 批号 */
    val batchNo: String = "",
    /** 有效期 as LocalDate.toEpochDay() */
    val expiryEpochDay: Long,
    val qtyIn: Int,
    val qtyRemaining: Int,
    val receivedAt: Long = System.currentTimeMillis(),
    val note: String = "",
    val notified180: Boolean = false,
    val notified90: Boolean = false,
)

object MovementType {
    const val IN = "IN"
    const val OUT = "OUT"
    const val ADJUST = "ADJ"
}

@Serializable
@Entity(
    tableName = "movements",
    indices = [Index("productId"), Index("timestamp"), Index("orderGroup")],
)
data class Movement(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val productId: Long,
    val lotId: Long?,
    val type: String,
    /** Always positive for IN/OUT; signed for ADJUST */
    val qty: Int,
    val customer: String = "",
    val note: String = "",
    /** Lines saved together (one order) share this id so they can be undone together */
    val orderGroup: String = "",
    val timestamp: Long = System.currentTimeMillis(),
)

/** Product with its current total stock and nearest expiry. */
data class ProductStock(
    val id: Long,
    val name: String,
    val spec: String,
    val unit: String,
    val aliases: String,
    val total: Int,
    val nearestExpiry: Long?,
) {
    val displayName: String get() = if (spec.isBlank()) name else "$name（$spec）"
}

data class LotWithProduct(
    val lotId: Long,
    val productId: Long,
    val name: String,
    val spec: String,
    val unit: String,
    val batchNo: String,
    val expiryEpochDay: Long,
    val qtyRemaining: Int,
)

data class MovementRow(
    val id: Long,
    val productId: Long,
    val name: String,
    val spec: String,
    val unit: String,
    val type: String,
    val qty: Int,
    val customer: String,
    val note: String,
    val orderGroup: String,
    val timestamp: Long,
    val batchNo: String?,
    val expiryEpochDay: Long?,
)

data class ProductQty(
    val productId: Long,
    val name: String,
    val spec: String,
    val unit: String,
    val qty: Int,
)

data class DayQty(val day: Long, val qty: Int)

data class SlowMover(
    val productId: Long,
    val name: String,
    val spec: String,
    val unit: String,
    val stock: Int,
    val soldInPeriod: Int,
    val lastOut: Long?,
)
