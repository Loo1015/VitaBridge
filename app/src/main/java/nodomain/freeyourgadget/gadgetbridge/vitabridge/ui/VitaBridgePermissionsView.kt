package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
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
        addView(header(), MATCH_PARENT, WRAP_CONTENT)
        addView(NestedScrollView(activity).apply {
            id = R.id.permissions_list
            clipChildren = true
            clipToPadding = true
            isFillViewport = true
            addView(activity.column().apply {
                setPadding(dp(20), dp(5), dp(20), dp(20))
                addPrimaryButton(requestAll)
                addView(VitaBridgePrivacyTransparencyCard.create(activity), MATCH_PARENT, WRAP_CONTENT)
                for (group in PermissionGroup.entries) {
                    addView(groupCard(group))
                }
            }, MATCH_PARENT, WRAP_CONTENT)
        }, LayoutParams(MATCH_PARENT, 0, 1f))
        refresh()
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

    private fun header() = LinearLayout(activity).apply {
        gravity = Gravity.CENTER_VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(dp(16), dp(6), dp(20), dp(8))
        addView(FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            val icon = ImageView(activity).apply {
                setImageResource(R.drawable.ic_vb_back)
                setColorFilter(ContextCompat.getColor(activity, R.color.vb_ink))
                setBackgroundResource(R.drawable.vb_bg_round_btn)
                elevation = dp(2).toFloat()
                setPadding(dp(11), dp(11), dp(11), dp(11))
                isDuplicateParentStateEnabled = true
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            addView(icon, FrameLayout.LayoutParams(dp(40), dp(40), Gravity.CENTER))
            VitaBridgeUiMode.applyRippleForeground(icon, 20)
            contentDescription = activity.getText(R.string.vb_settings_back)
            isFocusable = true
            setOnClickListener { activity.finish() }
        }, LayoutParams(dp(48), dp(48)))
        addView(activity.heading(activity.getText(R.string.vb_permissions_manage_all), 21f),
            LayoutParams(0, WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
                marginEnd = dp(8)
            })
        addView(grantedSummary)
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
