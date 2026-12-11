package nodomain.freeyourgadget.gadgetbridge.util.permissions

import android.app.Activity

/**
 * Requests several permissions in a row, continuing in [resume] after returning from Android UI.
 * Ordered flows batch adjacent runtime permissions and keep special accesses in their supplied order.
 */
class PermissionRequestQueue @JvmOverloads constructor(
    private val ordered: Boolean = false,
    private val onAbandon: (() -> Unit)? = null,
) {
    private val pending = ArrayDeque<GBPermission>()

    fun start(activity: Activity, permissions: Collection<GBPermission>) {
        cancel()
        pending.addAll(permissions)
        resume(activity)
    }

    fun cancel() = pending.clear()

    private fun abandon() {
        cancel()
        onAbandon?.invoke()
    }

    val isIdle: Boolean
        get() = pending.isEmpty()

    /**
     * Requests the next pending permissions.
     * Returns `true` if a new permission wave was dispatched in this call (even if [pending] is
     * now empty because the final wave was just launched), or `false` when nothing was dispatched.
     */
    fun resume(activity: Activity): Boolean {
        pending.removeAll { it.isGranted(activity) }
        if (pending.isEmpty()) {
            return false
        }
        if (ordered) {
            return resumeInOrder(activity)
        }
        val alone = pending.firstOrNull { it.isRequestedAlone }
        if (alone != null) {
            pending.remove(alone)
            alone.request(activity)
            return true
        }
        val together = pending.toList()
        pending.clear()
        GBPermission.requestTogether(activity, together)
        return true
    }

    private fun resumeInOrder(activity: Activity): Boolean {
        // Android requires foreground location before a separate background location request.
        pending.removeAll { it == GBPermission.BACKGROUND_LOCATION &&
            !GBPermission.LOCATION.isGranted(activity) && GBPermission.LOCATION !in pending }
        val next = pending.firstOrNull() ?: return false
        if (next.isRequestedAlone) {
            pending.removeFirst()
            next.requestMissing(activity, ::abandon)
        } else {
            val together = pending.takeWhile { !it.isRequestedAlone }
            repeat(together.size) { pending.removeFirst() }
            GBPermission.requestTogether(activity, together, ::abandon)
        }
        return true
    }
}
