package app.watify.data.upload

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.watify.MainActivity
import app.watify.R
import app.watify.WatifyApp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** One upload as background work, with a notification while it runs. */
class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as WatifyApp).container
        val id = inputData.getString(KEY_ID) ?: return Result.success()
        val job = container.uploadJobStore.get(id) ?: return Result.success()
        // Someone else signed in: the upload waits for its owner, who resumes it at login.
        if (container.awaitUserId() != job.userId) return Result.success()
        return coroutineScope {
            show(job.form.title, null)
            val notifications = launch {
                container.uploader.progress.collect { sending ->
                    if (sending?.first == id) show(job.form.title, sending.second)
                }
            }
            try {
                when (container.uploader.run(id)) {
                    Uploader.Outcome.Finished -> Result.success()
                    Uploader.Outcome.Retry -> Result.retry()
                }
            } finally {
                notifications.cancel()
            }
        }
    }

    private suspend fun show(title: String, percent: Int?) {
        try {
            setForeground(foregroundInfo(title, percent))
        } catch (_: IllegalStateException) {
            // The system refuses a foreground start from the background; the work goes on without it.
        }
    }

    private fun foregroundInfo(title: String, percent: Int?): ForegroundInfo {
        val context = ContextCompat.getContextForLanguage(applicationContext)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.upload_notification_channel), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(
            applicationContext, 0, Intent(applicationContext, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(applicationContext, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle(context.getString(R.string.upload_notification_title, title))
            .setProgress(100, percent ?: 0, percent == null || percent == 100)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(id.hashCode(), notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(id.hashCode(), notification)
        }
    }

    companion object {
        const val KEY_ID = "id"
        private const val CHANNEL = "uploads"
    }
}

class WorkManagerUploadQueue(private val context: Context) : UploadQueue {
    override fun enqueue(id: String) {
        val work = OneTimeWorkRequestBuilder<UploadWorker>()
            .setInputData(workDataOf(UploadWorker.KEY_ID to id))
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(name(id), ExistingWorkPolicy.KEEP, work)
    }

    override fun cancel(id: String) {
        WorkManager.getInstance(context).cancelUniqueWork(name(id))
    }

    private fun name(id: String) = "upload-$id"
}
