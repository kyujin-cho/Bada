/*
 * Copyright 2026 Bada contributors.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */
package dev.bluehouse.bada.ui

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.OvershootInterpolator
import android.widget.RadioGroup
import androidx.core.content.ContextCompat
import dev.bluehouse.bada.R
import dev.bluehouse.bada.ui.theme.AppThemes
import kotlin.math.abs

/**
 * A horizontal [RadioGroup] whose selection highlight is one indicator
 * that slides from the old segment to the new one, instead of each segment
 * switching its own background (#348).
 *
 * The indicator is the theme's `badaReceiveModeIndicator` drawable, drawn
 * under the children. It moves when the checked segment changes, going a
 * touch past the new segment and springing back, and snaps
 * into place on layout, so the first frame and a rotation never animate.
 *
 * A horizontal drag across the group carries the indicator with the
 * finger; letting go settles it on the nearest segment and selects that
 * one. Nothing is selected while the finger is still down, so a drag
 * across all three reports one change, not three.
 */
class SlidingSegmentGroup
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : RadioGroup(context, attrs) {
        private val indicator: Drawable? =
            ContextCompat.getDrawable(context, AppThemes.resourceId(context, R.attr.badaReceiveModeIndicator))
        private var indicatorLeft = 0f
        private var indicatorRight = 0f
        private var animator: ValueAnimator? = null
        private var externalListener: OnCheckedChangeListener? = null
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var downX = 0f
        private var dragging = false

        init {
            // A ViewGroup skips onDraw unless told otherwise.
            setWillNotDraw(false)
            super.setOnCheckedChangeListener { group, checkedId ->
                slideTo(checkedId)
                externalListener?.onCheckedChanged(group, checkedId)
            }
        }

        override fun setOnCheckedChangeListener(listener: OnCheckedChangeListener?) {
            externalListener = listener
        }

        override fun onLayout(
            changed: Boolean,
            l: Int,
            t: Int,
            r: Int,
            b: Int,
        ) {
            super.onLayout(changed, l, t, r, b)
            if (animator?.isRunning != true && !dragging) snapToChecked()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val drawable = indicator ?: return
            if (indicatorRight <= indicatorLeft) return
            drawable.setBounds(indicatorLeft.toInt(), paddingTop, indicatorRight.toInt(), height - paddingBottom)
            drawable.draw(canvas)
        }

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    dragging = false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && abs(event.x - downX) > touchSlop && segments().any { it.isEnabled }) {
                        dragging = true
                        animator?.cancel()
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
            }
            return dragging
        }

        @SuppressLint("ClickableViewAccessibility") // A drag only; taps still reach the segments.
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (!dragging) return super.onTouchEvent(event)
            when (event.actionMasked) {
                MotionEvent.ACTION_MOVE -> carryIndicatorTo(event.x)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragging = false
                    settleOnNearestSegment()
                }
            }
            return true
        }

        private fun segments(): List<View> = (0 until childCount).map(::getChildAt)

        /** Center the indicator on [x], kept inside the row of segments. */
        private fun carryIndicatorTo(x: Float) {
            val all = segments()
            val width = indicatorRight - indicatorLeft
            if (all.isEmpty() || width <= 0f) return
            val min = all.first().left.toFloat()
            val max = all.last().right.toFloat() - width
            indicatorLeft = (x - width / 2).coerceIn(min, max.coerceAtLeast(min))
            indicatorRight = indicatorLeft + width
            invalidate()
        }

        private fun settleOnNearestSegment() {
            val center = (indicatorLeft + indicatorRight) / 2
            val nearest = segments().filter { it.isEnabled }.minByOrNull { abs((it.left + it.right) / 2f - center) }
            // check() reports the change, which slides the indicator home;
            // an unchanged selection reports nothing, so slide it here.
            if (nearest == null ||
                nearest.id == checkedRadioButtonId
            ) {
                slideTo(checkedRadioButtonId)
            } else {
                check(nearest.id)
            }
        }

        override fun onDetachedFromWindow() {
            animator?.cancel()
            super.onDetachedFromWindow()
        }

        private fun snapToChecked() {
            val target = findViewById<View>(checkedRadioButtonId)
            indicatorLeft = target?.left?.toFloat() ?: 0f
            indicatorRight = target?.right?.toFloat() ?: 0f
            invalidate()
        }

        private fun slideTo(checkedId: Int) {
            val target = findViewById<View>(checkedId)
            animator?.cancel()
            // Nothing to slide from (first selection, not laid out yet) or to.
            if (target == null || !isLaidOut || indicatorRight <= indicatorLeft) {
                snapToChecked()
                return
            }
            val fromLeft = indicatorLeft
            val fromRight = indicatorRight
            animator =
                ValueAnimator.ofFloat(0f, 1f).apply {
                    duration = SLIDE_MILLIS
                    interpolator = OvershootInterpolator(OVERSHOOT_TENSION)
                    addUpdateListener {
                        // The fraction runs a little past 1 and comes back, so
                        // the indicator overshoots its segment and springs
                        // home. At either end of the track there is no room
                        // to overshoot into: the leading edge stops at the
                        // track's inner edge and the trailing edge keeps
                        // moving, so the pill squashes against the end and
                        // springs back to full width.
                        val fraction = it.animatedValue as Float
                        val left = fromLeft + (target.left - fromLeft) * fraction
                        val right = fromRight + (target.right - fromRight) * fraction
                        indicatorLeft = left.coerceAtLeast(paddingLeft.toFloat())
                        indicatorRight = right.coerceAtMost((width - paddingRight).toFloat())
                        invalidate()
                    }
                    start()
                }
        }

        private companion object {
            const val SLIDE_MILLIS = 340L
            const val OVERSHOOT_TENSION = 1.6f
        }
    }
