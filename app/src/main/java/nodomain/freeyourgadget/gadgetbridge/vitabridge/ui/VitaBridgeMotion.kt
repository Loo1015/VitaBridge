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

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.os.Build
import android.view.View
import android.view.ViewGroup
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Shared motion helpers for VitaBridge settings and sheet disclosures.
 * Animates height and alpha smoothly without touching clipChildren on scroll containers.
 */
object VitaBridgeMotion {
    private val INTERPOLATOR = FastOutSlowInInterpolator()

    @JvmStatic
    @JvmOverloads
    fun toggleExpand(
        body: View,
        expanded: Boolean,
        arrow: View? = null,
        durationMs: Long = if (expanded) 200L else 170L,
    ) {
        (body.getTag(R.id.vb_expand_animator_tag) as? Animator)?.cancel()
        body.setTag(R.id.vb_expand_animator_tag, null)
        arrow?.animate()?.cancel()

        val targetRotation = if (expanded) 270f else 90f
        val parentView = body.parent as? View

        val animatorsEnabled = Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ValueAnimator.areAnimatorsEnabled()
        if (!animatorsEnabled || parentView == null || !body.isAttachedToWindow) {
            body.visibility = if (expanded) View.VISIBLE else View.GONE
            body.alpha = 1f
            body.layoutParams?.let { lp ->
                if (lp.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                    lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                    body.layoutParams = lp
                }
            }
            arrow?.rotation = targetRotation
            return
        }

        arrow?.animate()
            ?.rotation(targetRotation)
            ?.setDuration(durationMs)
            ?.setInterpolator(INTERPOLATOR)
            ?.start()

        if (expanded) {
            val widthPx = parentView.width.takeIf { it > 0 } ?: body.resources.displayMetrics.widthPixels
            val lp = body.layoutParams ?: ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            val startHeight = if (body.visibility == View.VISIBLE && body.height > 0) body.height else 0
            val startAlpha = if (startHeight > 0) body.alpha else 0f

            body.measure(
                View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            )
            val targetHeight = body.measuredHeight.coerceAtLeast(1)
            if (startHeight == targetHeight && body.visibility == View.VISIBLE) {
                lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
                body.layoutParams = lp
                body.alpha = 1f
                return
            }

            lp.height = startHeight
            body.layoutParams = lp
            body.alpha = startAlpha
            body.visibility = View.VISIBLE

            val animator = ValueAnimator.ofInt(startHeight, targetHeight).apply {
                duration = durationMs
                interpolator = INTERPOLATOR
                addUpdateListener { anim ->
                    val frac = anim.animatedFraction
                    body.layoutParams?.let { params ->
                        params.height = anim.animatedValue as Int
                        body.layoutParams = params
                    }
                    body.alpha = startAlpha + (1f - startAlpha) * frac
                    body.requestLayout()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) {
                            body.layoutParams?.let { params ->
                                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                                body.layoutParams = params
                            }
                            body.alpha = 1f
                        }
                        if (body.getTag(R.id.vb_expand_animator_tag) === animation) {
                            body.setTag(R.id.vb_expand_animator_tag, null)
                        }
                    }
                })
            }
            body.setTag(R.id.vb_expand_animator_tag, animator)
            animator.start()
        } else {
            if (body.visibility != View.VISIBLE) {
                body.alpha = 1f
                return
            }
            val startHeight = body.height.coerceAtLeast(1)
            val startAlpha = body.alpha
            val animator = ValueAnimator.ofInt(startHeight, 0).apply {
                duration = durationMs
                interpolator = INTERPOLATOR
                addUpdateListener { anim ->
                    val frac = anim.animatedFraction
                    body.layoutParams?.let { params ->
                        params.height = anim.animatedValue as Int
                        body.layoutParams = params
                    }
                    body.alpha = startAlpha * (1f - frac)
                    body.requestLayout()
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (!cancelled) {
                            body.visibility = View.GONE
                            body.layoutParams?.let { params ->
                                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                                body.layoutParams = params
                            }
                            body.alpha = 1f
                        }
                        if (body.getTag(R.id.vb_expand_animator_tag) === animation) {
                            body.setTag(R.id.vb_expand_animator_tag, null)
                        }
                    }
                })
            }
            body.setTag(R.id.vb_expand_animator_tag, animator)
            animator.start()
        }
    }
}
