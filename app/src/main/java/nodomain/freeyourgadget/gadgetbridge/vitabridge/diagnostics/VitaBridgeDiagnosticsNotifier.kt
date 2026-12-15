package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.GB

internal object VitaBridgeDiagnosticsNotifier {
    internal const val REQUEST_CODE_OPEN = 1501
    internal const val REQUEST_CODE_STOP = 1502

    fun update(context: Context, snapshot: VitaBridgeDiagnostics.SessionSnapshot) {
        if (snapshot.phase == VitaBridgeDiagnostics.Phase.IDLE) {
            cancel(context)
            return
        }
        val appCtx = context.applicationContext ?: context
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appCtx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        runCatching {
            GB.createNotificationChannels(appCtx)
            val openPendingIntent = PendingIntent.getActivity(
                appCtx,
                REQUEST_CODE_OPEN,
                VitaBridgeDiagnosticsActivity.intentForActiveSession(appCtx, stopAndEdit = false),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

            val builder = NotificationCompat.Builder(appCtx, GB.NOTIFICATION_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_vb_notification_connected)
                .setOnlyAlertOnce(true)
                .setContentIntent(openPendingIntent)

            when (snapshot.phase) {
                VitaBridgeDiagnostics.Phase.RECORDING -> {
                    val stopPendingIntent = PendingIntent.getActivity(
                        appCtx,
                        REQUEST_CODE_STOP,
                        VitaBridgeDiagnosticsActivity.intentForActiveSession(appCtx, stopAndEdit = true),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                    builder
                        .setOngoing(true)
                        .setAutoCancel(false)
                        .setCategory(NotificationCompat.CATEGORY_STATUS)
                        .setShowWhen(true)
                        .setUsesChronometer(true)
                        .setWhen(System.currentTimeMillis() + snapshot.remainingMs())
                        .setContentTitle(appCtx.getString(R.string.vb_diagnostics_notif_recording_title))
                        .setContentText(
                            appCtx.resources.getQuantityString(
                                R.plurals.vb_diagnostics_notif_recording_text,
                                snapshot.eventCount,
                                snapshot.eventCount,
                            )
                        )
                        .addAction(0, appCtx.getString(R.string.vb_diagnostics_notif_stop_action), stopPendingIntent)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                        builder.setChronometerCountDown(true)
                    }
                }
                VitaBridgeDiagnostics.Phase.READY -> {
                    builder
                        .setOngoing(false)
                        .setAutoCancel(false)
                        .setUsesChronometer(false)
                        .setShowWhen(true)
                        .setWhen(snapshot.endedAtWallMs ?: System.currentTimeMillis())
                        .setContentTitle(appCtx.getString(R.string.vb_diagnostics_notif_ready_title))
                        .setContentText(
                            appCtx.resources.getQuantityString(
                                R.plurals.vb_diagnostics_notif_ready_text,
                                snapshot.eventCount,
                                snapshot.eventCount,
                            )
                        )
                }
                VitaBridgeDiagnostics.Phase.IDLE -> return
            }

            NotificationManagerCompat.from(appCtx).notify(GB.NOTIFICATION_ID_DIAGNOSTICS, builder.build())
        }
    }

    fun cancel(context: Context) {
        val appCtx = context.applicationContext ?: context
        runCatching {
            NotificationManagerCompat.from(appCtx).cancel(GB.NOTIFICATION_ID_DIAGNOSTICS)
        }
    }
}
