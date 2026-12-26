/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.AppCompatImageButton
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R

internal object VitaBridgeSearchBar {
    internal const val DEFAULT_DEBOUNCE_MS = 180L

    class Handle(val card: MaterialCardView, val input: AppCompatEditText, val clearButton: View) {
        fun onQueryChanged(listener: (String) -> Unit) {
            onQueryChanged(DEFAULT_DEBOUNCE_MS, listener)
        }

        fun onQueryChanged(debounceMs: Long, listener: (String) -> Unit) {
            val mainHandler = Handler(Looper.getMainLooper())
            var pendingRunnable: Runnable? = null

            fun cancelPending() {
                pendingRunnable?.let { mainHandler.removeCallbacks(it) }
                pendingRunnable = null
            }

            input.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit

                override fun onViewDetachedFromWindow(v: View) {
                    cancelPending()
                }
            })

            input.doAfterTextChanged { editable ->
                cancelPending()
                val query = editable?.toString().orEmpty()
                if (debounceMs <= 0L || query.isEmpty() || !input.isAttachedToWindow) {
                    listener(query)
                } else {
                    val runnable = Runnable {
                        pendingRunnable = null
                        listener(query)
                    }
                    pendingRunnable = runnable
                    mainHandler.postDelayed(runnable, debounceMs)
                }
            }
        }
    }

    fun create(context: Context, hint: CharSequence, bottomMarginDp: Int = 0): Handle {
        fun dp(value: Int) = VitaBridgeUiMode.dp(context, value)

        val height = dp(48)
        val muted = ContextCompat.getColor(context, R.color.vb_ink3)
        val card = VitaBridgeSurfaces.card(context, bottomMarginDp = bottomMarginDp).apply {
            radius = dp(24).toFloat()
            preventCornerOverlap = false
            layoutParams.height = height
        }
        val icon = AppCompatImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
            setImageResource(R.drawable.ic_vb_search)
            setColorFilter(muted)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val input = AppCompatEditText(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply { marginStart = dp(10) }
            this.hint = hint
            textSize = 14f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            setHintTextColor(muted)
            inputType = InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = null
            setPadding(0, 0, 0, 0)
            minHeight = height
        }
        val clearButton = AppCompatImageButton(context).apply {
            layoutParams = LinearLayout.LayoutParams(height, height)
            setImageResource(R.drawable.ic_close)
            setColorFilter(muted)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            contentDescription = context.getText(R.string.vb_dialog_clear_input)
            background = null
            VitaBridgeUiMode.applyRippleForeground(this, 24)
            visibility = View.GONE
            setOnClickListener {
                input.requestFocus()
                input.text?.clear()
            }
        }
        input.doAfterTextChanged { clearButton.isVisible = !it.isNullOrEmpty() }

        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPaddingRelative(dp(16), 0, dp(8), 0)
            addView(icon)
            addView(input)
            addView(clearButton)
        }
        card.addView(row, MATCH_PARENT, MATCH_PARENT)
        return Handle(card, input, clearButton)
    }
}
