package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.Toast
import androidx.core.net.toUri
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.actionPill
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.card
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.column
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.dp
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.heading
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionViews.label

object VitaBridgePrivacyTransparencyCard {
    private const val SOURCE_URL = "https://github.com/Loo1015/VitaBridge"
    const val PRIVACY_POLICY_URL_ZH = "https://vitabridge.org/legal/privacy/"
    const val PRIVACY_POLICY_URL_EN = "https://vitabridge.org/en/legal/privacy/"

    @JvmStatic
    fun privacyPolicyUrl(isChinese: Boolean): String =
        if (isChinese) PRIVACY_POLICY_URL_ZH else PRIVACY_POLICY_URL_EN

    @JvmStatic
    fun create(context: Context): LinearLayout {
        val content = context.column().apply {
            setPadding(context.dp(16), context.dp(14), context.dp(16), context.dp(14))
            addView(context.heading(context.getText(R.string.vb_permissions_privacy_title)))
            addView(context.label(context.getText(R.string.vb_permissions_privacy_summary), 13f, R.color.vb_ink2).apply {
                setPadding(0, context.dp(6), 0, context.dp(10))
                setLineSpacing(context.dp(2).toFloat(), 1f)
            })
            val stackActions = context.resources.configuration.fontScale >= 1.5f
            addView(LinearLayout(context).apply {
                orientation = if (stackActions) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                val gitHubParams = if (stackActions) {
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(8) }
                } else {
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = context.dp(8) }
                }
                val policyParams = if (stackActions) {
                    LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                } else {
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                }
                addView(context.actionPill(context.getText(R.string.vb_permissions_privacy_github), R.drawable.vb_bg_pill_sunk_outline) {
                    openUrl(context, SOURCE_URL)
                }, gitHubParams)
                addView(context.actionPill(context.getText(R.string.vb_permissions_privacy_policy), R.drawable.vb_bg_pill_sunk_outline) {
                    showPrivacyPolicy(context)
                }, policyParams)
            })
        }
        return VitaBridgeSurfaces.cardColumn(context).apply { addView(context.card(content)) }
    }

    fun showPrivacyPolicy(context: Context) {
        VitaBridgeDialogs.showConfirm(
            context = context,
            title = context.getText(R.string.vb_permissions_privacy_policy_title),
            message = context.getText(R.string.vb_permissions_privacy_policy_body),
            positiveLabel = context.getText(android.R.string.ok),
            negativeLabel = null,
            auxiliaryLabel = context.getText(R.string.vb_permissions_privacy_policy_online),
            onAuxiliary = {
                val url = privacyPolicyUrl(VitaBridgeAuthKeyGuideHelper.isChineseLanguage(context))
                openUrl(context, url)
            },
            onConfirm = {},
        )
    }

    private fun openUrl(context: Context, url: String) {
        val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
            if (context !is Activity) {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, R.string.vb_permissions_browser_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
}
