package com.yaopin.kucun.notify

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.yaopin.kucun.R
import com.yaopin.kucun.data.AppDatabase
import com.yaopin.kucun.data.Lot
import com.yaopin.kucun.ui.MainActivity
import java.time.LocalDate
import java.util.concurrent.TimeUnit

class ExpiryWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result {
        val dao = AppDatabase.get(applicationContext).dao()
        val today = LocalDate.now().toEpochDay()

        // 3-month warnings take priority; a lot that gets one is also marked for the 6-month one.
        val due90 = dao.lotsToNotify90(today + DAYS_90)
        val due180 = dao.lotsToNotify180(today + DAYS_180).filter { l -> due90.none { it.id == l.id } }

        if (due90.isNotEmpty()) {
            if (notify(NOTIF_ID_90, "⚠ ${due90.size} 个批次 3 个月内到期", describe(due90, dao))) {
                dao.markNotified90(due90.map { it.id })
            }
        }
        if (due180.isNotEmpty()) {
            if (notify(NOTIF_ID_180, "${due180.size} 个批次半年内到期", describe(due180, dao))) {
                dao.markNotified180(due180.map { it.id })
            }
        }
        return Result.success()
    }

    private suspend fun describe(lots: List<Lot>, dao: com.yaopin.kucun.data.InventoryDao): String {
        val shown = lots.sortedBy { it.expiryEpochDay }.take(8)
        val products = shown.map { it.productId }.distinct().associateWith { dao.getProduct(it) }
        return shown.joinToString("\n") { l ->
            val p = products[l.productId]
            "${p?.displayName ?: "?"}  ${LocalDate.ofEpochDay(l.expiryEpochDay)} 到期  剩${l.qtyRemaining}${p?.unit ?: ""}"
        } + if (lots.size > 8) "\n…等共 ${lots.size} 个批次" else ""
    }

    /** Returns false when notifications are not allowed, so the lot stays pending. */
    private fun notify(id: Int, title: String, text: String): Boolean {
        val ctx = applicationContext
        ensureChannel(ctx)
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val pi = PendingIntent.getActivity(
            ctx, id,
            Intent(ctx, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, "expiry"),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text.lineSequence().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pi)
            .setAutoCancel(true)
            .build()
        return try {
            NotificationManagerCompat.from(ctx).notify(id, n); true
        } catch (_: SecurityException) {
            false
        }
    }

    companion object {
        const val CHANNEL = "expiry"
        const val DAYS_180 = 182L
        const val DAYS_90 = 91L
        private const val NOTIF_ID_90 = 90
        private const val NOTIF_ID_180 = 180

        fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL, "效期提醒", NotificationManager.IMPORTANCE_HIGH).apply {
                        description = "药品到期前 6 个月和 3 个月提醒"
                    }
                )
            }
        }

        fun schedule(ctx: Context) {
            val wm = WorkManager.getInstance(ctx)
            wm.enqueueUniquePeriodicWork(
                "expiry-check",
                ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<ExpiryWorker>(12, TimeUnit.HOURS).build(),
            )
        }

        fun runNow(ctx: Context) {
            WorkManager.getInstance(ctx).enqueue(OneTimeWorkRequestBuilder<ExpiryWorker>().build())
        }
    }
}
