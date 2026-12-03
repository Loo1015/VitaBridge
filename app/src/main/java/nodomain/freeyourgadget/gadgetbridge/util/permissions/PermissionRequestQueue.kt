package nodomain.freeyourgadget.gadgetbridge.util.permissions

import android.app.Activity

/**
 * Requests several permissions in a row, continuing in [resume] after returning from Android UI.
 * Ordered flows batch adjacent runtime permissions and keep special accesses in their supplied order.
 */
class PermissionRequestQueue @JvmOverloads constructor(private val ordered: Boolean = false) {
    private val pending = ArrayDeque<GBPermission>()

    fun start(activity: Activity, permissions: Collection<GBPermission>) {
        cancel()
        pending.addAll(permissions)
        resume(activity)
    }

    fun cancel() = pending.clear()

    /**
     * Requests the next pending permissions.
     */
    fun resume(activity: Activity) {
        pending.removeAll { it.isGranted(activity) }
        if (pending.isEmpty()) {
            return
        }
        if (ordered) {
            resumeInOrder(activity)
            return
        }
        val alone = pending.firstOrNull { it.isRequestedAlone }
        if (alone != null) {
            pending.remove(alone)
            alone.request(activity)
            return
        }
        val together = pending.toList()
        pending.clear()
        GBPermission.requestTogether(activity, together)
    }

    private fun resumeInOrder(activity: Activity) {
        // Android requires foreground location before a separate background location request.
        pending.removeAll { it == GBPermission.BACKGROUND_LOCATION &&
            !GBPermission.LOCATION.isGranted(activity) && GBPermission.LOCATION !in pending }
        val next = pending.firstOrNull() ?: return
        if (next.isRequestedAlone) {
            pending.removeFirst()
            next.requestMissing(activity, ::cancel)
        } else {
            val together = pending.takeWhile { !it.isRequestedAlone }
            repeat(together.size) { pending.removeFirst() }
            GBPermission.requestTogether(activity, together, ::cancel)
        }
    }
}
