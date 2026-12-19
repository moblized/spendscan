package com.moblized.spendscan.remind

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
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.moblized.spendscan.App
import com.moblized.spendscan.MainActivity
import com.moblized.spendscan.R
import com.moblized.spendscan.data.Reminders
import com.moblized.spendscan.ui.reminderText
import com.moblized.spendscan.ui.reminderTitle
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** Checks once a day for return and warranty dates coming up, and sends a notification for each. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        ReminderNotices.send(applicationContext as App, LocalDate.now())
        return Result.success()
    }
}

object ReminderNotices {
    private const val CHANNEL = "reminders"
    const val ACTION_OPEN_RECEIPT = "com.moblized.spendscan.OPEN_RECEIPT"
    const val EXTRA_RECEIPT_ID = "receiptId"

    /** Android 13 and later asks before an app can send notifications. */
    fun allowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    /**
     * Sends a notification for each date coming up that hasn't had one, and returns how many went. Without permission
     * nothing is marked as sent, so they go once it's given.
     */
    suspend fun send(app: App, today: LocalDate): Int {
        if (!app.prefs.extras.value.reminders || !allowed(app)) return 0
        val due = Reminders.toNotify(app.dao.receiptsWithDatesAheadNow(today.toEpochDay()), today)
            .filterNot { app.prefs.wasReminded(Reminders.key(it)) }
        if (due.isEmpty()) return 0
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Return and warranty reminders", NotificationManager.IMPORTANCE_DEFAULT)
            channel.description = "A few days before a return-by date, and a month before a warranty ends."
            app.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
        val manager = NotificationManagerCompat.from(app)
        var sent = 0
        for (r in due) {
            val open = PendingIntent.getActivity(
                app,
                r.receiptId.toInt(),
                Intent(app, MainActivity::class.java)
                    .setAction(ACTION_OPEN_RECEIPT)
                    .putExtra(EXTRA_RECEIPT_ID, r.receiptId)
                    .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            val notice = NotificationCompat.Builder(app, CHANNEL)
                .setSmallIcon(R.drawable.ic_calendar)
                .setContentTitle(reminderTitle(r))
                .setContentText(reminderText(r))
                .setStyle(NotificationCompat.BigTextStyle().bigText(reminderText(r)))
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(app, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return sent
            }
            runCatching { manager.notify(Reminders.key(r).hashCode(), notice) }.onSuccess {
                app.prefs.markReminded(Reminders.key(r))
                sent++
            }
        }
        return sent
    }
}

object ReminderWork {
    private const val DAILY = "reminders"
    private const val NOW = "reminders-now"

    /** Once a day, around 9 in the morning, so a notification doesn't come in the night. */
    fun schedule(context: Context) {
        val now = LocalDateTime.now()
        var next = now.toLocalDate().atTime(9, 0)
        if (!next.isAfter(now)) next = next.plusDays(1)
        val request = PeriodicWorkRequestBuilder<ReminderWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, next).toMinutes(), TimeUnit.MINUTES)
            .build()
        // WorkManager isn't there in some tests.
        runCatching { WorkManager.getInstance(context).enqueueUniquePeriodicWork(DAILY, ExistingPeriodicWorkPolicy.KEEP, request) }
    }

    fun cancel(context: Context) {
        runCatching { WorkManager.getInstance(context).cancelUniqueWork(DAILY) }
    }

    /** Checks straight away, for a date just set that's already close. */
    fun runNow(context: Context) {
        runCatching {
            WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<ReminderWorker>().build())
        }
    }
}
