package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import nodomain.freeyourgadget.gadgetbridge.util.permissions.PermissionRequestQueue
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.addPrimaryButton
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.card
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.column
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.dp
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.grantedPill
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.heading
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.label
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.permissionRow
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.primaryButton

/** Direction A content for the debug permission manager. */
class VitaBridgePermissionsView(private val activity: Activity) : LinearLayout(activity) {
    private val permissions = GBPermission.entries.filter { it.isAvailable(activity) }
    private val queue = PermissionRequestQueue(ordered = true)
    private val grantedSummary = activity.grantedPill("")
    private val requestAll = activity.primaryButton(activity.getText(R.string.vb_permissions_request_all)) {
        queue.start(activity, permissions)
    }
    private val rows = mutableMapOf<GBPermission, VitaBridgePermissionViews.PermissionRow>()

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        setBackgroundColor(VitaBridgeUiMode.canvasColor(activity))
        val bars = WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
            val safeArea = insets.getInsets(bars)
            v.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
            insets
        }
        // Always the exact scaffold skeleton (CoordinatorLayout + collapsing AppBar + strict
        // NestedScrollView), whether this view is the whole page or host chrome wraps it. When the
        // host still shows its ActionBar the in-view header would duplicate the title, so it collapses.
        val root = VitaBridgePageScaffold.buildRootInternal(
            activity,
            headerHandle = headerHandle(),
            content = permissionContent(),
            applyInsetsOnSelf = false,
        )
        root.scrollView.id = R.id.permissions_list
        if ((activity as? AppCompatActivity)?.supportActionBar?.isShowing == true) {
            root.header.visibility = GONE
        }
        addView(root.root, MATCH_PARENT, MATCH_PARENT)
        refresh()
    }

    private fun permissionContent(): LinearLayout = VitaBridgePageScaffold.newContent(
        activity,
        paddingTopDp = 5,
        paddingBottomDp = 20,
    ).apply {
        addPrimaryButton(requestAll)
        addView(VitaBridgePrivacyTransparencyCard.create(activity), MATCH_PARENT, WRAP_CONTENT)
        for (group in PermissionGroup.entries) {
            addView(groupCard(group))
        }
    }

    fun resumeRequests() {
        refresh()
        queue.resume(activity)
    }

    private fun refresh() {
        val granted = permissions.count { permission ->
            permission.isGranted(activity).also { rows.getValue(permission).update(it) }
        }
        grantedSummary.text = activity.getString(R.string.vb_permissions_granted_summary, granted, permissions.size)
        requestAll.isEnabled = granted < permissions.size
        requestAll.alpha = if (requestAll.isEnabled) 1f else 0.55f
    }

    /** Same single header implementation as every other page; granted summary rides the trailing slot. */
    private fun headerHandle(): VitaBridgePageScaffold.HeaderHandle =
        VitaBridgePageScaffold.buildHeader(
            activity,
            title = activity.getText(R.string.vb_permissions_manage_all),
            onBack = { activity.finish() },
        ).let { handle ->
            handle.header.addView(grantedSummary, LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            handle
        }

    private fun groupCard(group: PermissionGroup) = activity.card(activity.column().apply {
        setPadding(dp(16), dp(14), dp(16), dp(6))
        addView(activity.heading(activity.getText(group.title)))
        val groupPermissions = permissions.filter { VitaBridgePermissionCatalog.groupOf(it) == group }
        if (groupPermissions.isEmpty()) {
            addView(activity.label(activity.getText(R.string.vb_permissions_none), 13f, R.color.vb_ink2).apply {
                setPadding(0, dp(8), 0, dp(8))
            })
        }
        for (permission in groupPermissions) {
            val row = activity.permissionRow(permission) {
                queue.cancel()
                permission.request(activity)
            }
            rows[permission] = row
            addView(row, MATCH_PARENT, WRAP_CONTENT)
        }
    })

    private fun dp(value: Int) = activity.dp(value)
}
