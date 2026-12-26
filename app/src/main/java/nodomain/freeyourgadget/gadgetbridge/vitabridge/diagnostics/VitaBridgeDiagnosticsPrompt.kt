package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.app.Activity
import android.app.Application
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import java.lang.ref.WeakReference

/**
 * Shows a one-shot in-app prompt when a 2-minute diagnostic recording finishes automatically.
 * If the app is in the background when the timer expires, the prompt is deferred until the
 * user returns to any non-diagnostics Activity.
 */
object VitaBridgeDiagnosticsPrompt {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var installed = false
    private var resumedActivityRef: WeakReference<Activity>? = null
    private var activeDialogRef: WeakReference<AlertDialog>? = null
    private var pendingGeneration: Long? = null
    private var shownGeneration: Long? = null
    private var pendingEventCount: Int = 0

    internal var testPromptListener: ((generation: Long, eventCount: Int) -> Unit)? = null

    @JvmStatic
    fun install(application: Application) {
        if (installed) return
        installed = true
        application.registerActivityLifecycleCallbacks(
            object : Application.ActivityLifecycleCallbacks {
                override fun onActivityResumed(activity: Activity) {
                    resumedActivityRef = WeakReference(activity)
                    maybeShowPending(activity)
                }

                override fun onActivityPaused(activity: Activity) {
                    if (resumedActivityRef?.get() === activity) {
                        resumedActivityRef = null
                    }
                }

                override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
                override fun onActivityStarted(activity: Activity) = Unit
                override fun onActivityStopped(activity: Activity) = Unit
                override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
                override fun onActivityDestroyed(activity: Activity) = Unit
            },
        )
    }

    internal fun onAutoSealed(
        @Suppress("UNUSED_PARAMETER") context: Context,
        snapshot: VitaBridgeDiagnostics.SessionSnapshot,
        generation: Long,
    ) {
        if (snapshot.phase != VitaBridgeDiagnostics.Phase.READY) return
        synchronized(this) {
            if (shownGeneration == generation || pendingGeneration == generation) return
            pendingGeneration = generation
            pendingEventCount = snapshot.eventCount
        }
        testPromptListener?.invoke(generation, snapshot.eventCount)
        if (!VitaBridgeUiMode.isEnabled()) return
        mainHandler.post {
            val activity = resumedActivityRef?.get() ?: return@post
            maybeShowPending(activity)
        }
    }

    internal fun clearPending() {
        synchronized(this) {
            pendingGeneration = null
            pendingEventCount = 0
        }
        mainHandler.post {
            activeDialogRef?.get()?.dismiss()
            activeDialogRef = null
        }
    }

    internal fun resetForTesting() {
        synchronized(this) {
            pendingGeneration = null
            shownGeneration = null
            pendingEventCount = 0
            testPromptListener = null
        }
    }

    private fun maybeShowPending(activity: Activity) {
        if (!VitaBridgeUiMode.isEnabled()) return
        if (activity.isFinishing || activity.isDestroyed) return

        val (gen, eventCount) = synchronized(this) {
            val pending = pendingGeneration ?: return
            if (shownGeneration == pending) {
                pendingGeneration = null
                return
            }
            if (activity is VitaBridgeDiagnosticsActivity) {
                shownGeneration = pending
                pendingGeneration = null
                return
            }
            pending to pendingEventCount
        }

        val currentSnap = VitaBridgeDiagnostics.snapshot(activity)
        if (currentSnap.phase != VitaBridgeDiagnostics.Phase.READY) {
            synchronized(this) {
                if (pendingGeneration == gen) pendingGeneration = null
            }
            return
        }

        synchronized(this) {
            shownGeneration = gen
            pendingGeneration = null
        }

        val message = if (eventCount > 0) {
            val countText = activity.resources.getQuantityString(
                R.plurals.vb_diagnostics_event_count,
                eventCount,
                eventCount,
            )
            activity.getString(R.string.vb_diagnostics_finished_dialog_body, countText)
        } else {
            activity.getString(R.string.vb_diagnostics_finished_dialog_body_empty)
        }

        runCatching {
            activeDialogRef?.get()?.dismiss()
            val dialog = VitaBridgeDialogs.showConfirm(
                context = activity,
                title = activity.getString(R.string.vb_diagnostics_finished_dialog_title),
                message = message,
                positiveLabel = activity.getString(R.string.vb_diagnostics_finished_dialog_fill),
                negativeLabel = activity.getString(R.string.vb_diagnostics_finished_dialog_later),
            ) {
                VitaBridgeDiagnosticsActivity.openActive(activity)
            }
            activeDialogRef = WeakReference(dialog)
        }
    }
}
