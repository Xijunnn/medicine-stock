package com.yaopin.kucun.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface InventoryDao {
    // ---------- products ----------
    @Insert
    suspend fun insertProduct(p: Product): Long

    @Update
    suspend fun updateProduct(p: Product)

    @Query("SELECT * FROM products WHERE id = :id")
    suspend fun getProduct(id: Long): Product?

    @Query("SELECT * FROM products WHERE id = :id")
    fun observeProduct(id: Long): Flow<Product?>

    @Query("SELECT * FROM products WHERE archived = 0 ORDER BY name")
    suspend fun activeProducts(): List<Product>

    @Query("SELECT * FROM products ORDER BY id")
    suspend fun allProducts(): List<Product>

    @Query("SELECT * FROM products WHERE name = :name AND spec = :spec LIMIT 1")
    suspend fun findProduct(name: String, spec: String): Product?

    @Query(
        """
        SELECT p.id, p.name, p.spec, p.unit, p.aliases,
               COALESCE(SUM(l.qtyRemaining), 0) AS total,
               MIN(CASE WHEN l.qtyRemaining > 0 THEN l.expiryEpochDay END) AS nearestExpiry
        FROM products p LEFT JOIN lots l ON l.productId = p.id
        WHERE p.archived = 0
        GROUP BY p.id
        ORDER BY p.name
        """
    )
    fun observeProductStock(): Flow<List<ProductStock>>

    @Query(
        """
        SELECT p.id, p.name, p.spec, p.unit, p.aliases,
               COALESCE(SUM(l.qtyRemaining), 0) AS total,
               MIN(CASE WHEN l.qtyRemaining > 0 THEN l.expiryEpochDay END) AS nearestExpiry
        FROM products p LEFT JOIN lots l ON l.productId = p.id
        WHERE p.archived = 0
        GROUP BY p.id
        ORDER BY p.name
        """
    )
    suspend fun productStock(): List<ProductStock>

    // ---------- lots ----------
    @Insert
    suspend fun insertLot(l: Lot): Long

    @Update
    suspend fun updateLot(l: Lot)

    @Query("DELETE FROM lots WHERE id = :id")
    suspend fun deleteLot(id: Long)

    @Query("SELECT * FROM lots WHERE id = :id")
    suspend fun getLot(id: Long): Lot?

    @Query("SELECT * FROM lots ORDER BY id")
    suspend fun allLots(): List<Lot>

    @Query("SELECT * FROM lots WHERE productId = :productId ORDER BY expiryEpochDay")
    fun observeLots(productId: Long): Flow<List<Lot>>

    /** FEFO order: nearest expiry first. */
    @Query("SELECT * FROM lots WHERE productId = :productId AND qtyRemaining > 0 ORDER BY expiryEpochDay, id")
    suspend fun availableLots(productId: Long): List<Lot>

    @Query(
        """
        SELECT l.id AS lotId, p.id AS productId, p.name, p.spec, p.unit, l.batchNo, l.expiryEpochDay, l.qtyRemaining
        FROM lots l JOIN products p ON p.id = l.productId
        WHERE l.qtyRemaining > 0 AND l.expiryEpochDay <= :untilEpochDay
        ORDER BY l.expiryEpochDay
        """
    )
    fun observeExpiringLots(untilEpochDay: Long): Flow<List<LotWithProduct>>

    @Query(
        """
        SELECT l.id AS lotId, p.id AS productId, p.name, p.spec, p.unit, l.batchNo, l.expiryEpochDay, l.qtyRemaining
        FROM lots l JOIN products p ON p.id = l.productId
        WHERE l.qtyRemaining > 0 AND l.expiryEpochDay <= :untilEpochDay
        ORDER BY l.expiryEpochDay
        """
    )
    suspend fun expiringLots(untilEpochDay: Long): List<LotWithProduct>

    @Query("UPDATE lots SET notified180 = 1 WHERE id IN (:ids)")
    suspend fun markNotified180(ids: List<Long>)

    @Query("UPDATE lots SET notified90 = 1, notified180 = 1 WHERE id IN (:ids)")
    suspend fun markNotified90(ids: List<Long>)

    @Query("SELECT * FROM lots WHERE qtyRemaining > 0 AND expiryEpochDay <= :until AND notified180 = 0")
    suspend fun lotsToNotify180(until: Long): List<Lot>

    @Query("SELECT * FROM lots WHERE qtyRemaining > 0 AND expiryEpochDay <= :until AND notified90 = 0")
    suspend fun lotsToNotify90(until: Long): List<Lot>

    // ---------- movements ----------
    @Insert
    suspend fun insertMovement(m: Movement): Long

    @Query("SELECT * FROM movements WHERE orderGroup = :group")
    suspend fun movementsInGroup(group: String): List<Movement>

    @Query("DELETE FROM movements WHERE orderGroup = :group")
    suspend fun deleteGroup(group: String)

    @Query("DELETE FROM movements WHERE id = :id")
    suspend fun deleteMovement(id: Long)

    @Query("SELECT * FROM movements ORDER BY id")
    suspend fun allMovements(): List<Movement>

    @Query("SELECT COUNT(*) FROM movements WHERE lotId = :lotId AND type != 'IN'")
    suspend fun nonInMovementCount(lotId: Long): Int

    @Query(
        """
        SELECT m.id, m.productId, p.name, p.spec, p.unit, m.type, m.qty, m.customer, m.note, m.orderGroup, m.timestamp,
               l.batchNo AS batchNo, l.expiryEpochDay AS expiryEpochDay
        FROM movements m
        JOIN products p ON p.id = m.productId
        LEFT JOIN lots l ON l.id = m.lotId
        ORDER BY m.timestamp DESC, m.id DESC
        LIMIT :limit
        """
    )
    fun observeRecentMovements(limit: Int): Flow<List<MovementRow>>

    @Query(
        """
        SELECT m.id, m.productId, p.name, p.spec, p.unit, m.type, m.qty, m.customer, m.note, m.orderGroup, m.timestamp,
               l.batchNo AS batchNo, l.expiryEpochDay AS expiryEpochDay
        FROM movements m
        JOIN products p ON p.id = m.productId
        LEFT JOIN lots l ON l.id = m.lotId
        WHERE m.productId = :productId
        ORDER BY m.timestamp DESC, m.id DESC
        LIMIT 200
        """
    )
    fun observeProductMovements(productId: Long): Flow<List<MovementRow>>

    // ---------- analytics ----------
    @Query(
        """
        SELECT m.productId, p.name, p.spec, p.unit, SUM(m.qty) AS qty
        FROM movements m JOIN products p ON p.id = m.productId
        WHERE m.type = 'OUT' AND m.timestamp >= :from AND m.timestamp < :to
        GROUP BY m.productId
        ORDER BY qty DESC
        """
    )
    suspend fun salesByProduct(from: Long, to: Long): List<ProductQty>

    @Query("SELECT timestamp, qty FROM movements WHERE type = 'OUT' AND timestamp >= :from AND timestamp < :to")
    suspend fun outEvents(from: Long, to: Long): List<TimeQty>

    @Query(
        """
        SELECT p.id AS productId, p.name, p.spec, p.unit,
               (SELECT COALESCE(SUM(qtyRemaining), 0) FROM lots WHERE productId = p.id) AS stock,
               (SELECT COALESCE(SUM(qty), 0) FROM movements WHERE productId = p.id AND type = 'OUT' AND timestamp >= :from) AS soldInPeriod,
               (SELECT MAX(timestamp) FROM movements WHERE productId = p.id AND type = 'OUT') AS lastOut
        FROM products p
        WHERE p.archived = 0
        """
    )
    suspend fun productActivity(from: Long): List<SlowMover>

    @Query("DELETE FROM movements")
    suspend fun clearMovements()

    @Query("DELETE FROM lots")
    suspend fun clearLots()

    @Query("DELETE FROM products")
    suspend fun clearProducts()

    @Insert
    suspend fun insertProducts(items: List<Product>)

    @Insert
    suspend fun insertLots(items: List<Lot>)

    @Insert
    suspend fun insertMovements(items: List<Movement>)
}

data class TimeQty(val timestamp: Long, val qty: Int)
