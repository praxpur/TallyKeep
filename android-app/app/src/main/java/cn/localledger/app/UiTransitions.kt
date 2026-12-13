package cn.localledger.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.app.Activity
import android.content.Context
import android.graphics.Path
import android.view.View
import android.view.ViewGroup
import android.view.animation.Interpolator
import android.view.animation.PathInterpolator
import android.widget.Scroller
import androidx.transition.AutoTransition
import androidx.transition.TransitionManager
import androidx.viewpager.widget.ViewPager
import kotlin.math.abs

/** Shared Material 3 motion curves and low-overhead view/activity transitions. */
object UiTransitions {
    const val DURATION_TAB_SLIDE = 280
    const val DURATION_SUBPAGE_ENTER = 220
    const val DURATION_SUBPAGE_BACK = 190
    private const val SLIDE_DISTANCE_DP = 30f

    private val EMPHASIZED: Interpolator = createEmphasizedInterpolator()

    private fun createEmphasizedInterpolator(): Interpolator {
        val path = Path()
        path.moveTo(0f, 0f)
        path.cubicTo(0.05f, 0f, 0.133333f, 0.06f, 0.166666f, 0.4f)
        path.cubicTo(0.208333f, 0.82f, 0.25f, 1f, 1f, 1f)
        return PathInterpolator(path)
    }

    private fun dp(view: View, value: Float): Float {
        return value * view.resources.displayMetrics.density
    }

    /** Plays a crisp Material shared-axis-X entrance after swapping view content synchronously. */
    @JvmStatic
    fun playSlideTransition(target: View?, direction: Int) {
        if (target == null) return
        target.animate().cancel()
        if (direction == 0) {
            target.alpha = 1f
            target.translationX = 0f
            return
        }
        target.alpha = 0.25f
        target.translationX = direction * dp(target, SLIDE_DISTANCE_DP)
        target.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(if (direction > 0) DURATION_SUBPAGE_ENTER.toLong() else DURATION_SUBPAGE_BACK.toLong())
            .setInterpolator(EMPHASIZED)
            .withLayer()
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    target.alpha = 1f
                    target.translationX = 0f
                }

                override fun onAnimationEnd(animation: Animator) {
                    target.alpha = 1f
                    target.translationX = 0f
                }
            })
            .start()
    }

    /** Animates an overlay container sliding in cleanly from the trailing edge. */
    @JvmStatic
    fun showOverlay(overlay: View?) {
        if (overlay == null) return
        overlay.animate().cancel()
        overlay.visibility = View.VISIBLE
        overlay.alpha = 0f
        overlay.translationX = dp(overlay, SLIDE_DISTANCE_DP)
        overlay.animate()
            .alpha(1f)
            .translationX(0f)
            .setDuration(DURATION_SUBPAGE_ENTER.toLong())
            .setInterpolator(EMPHASIZED)
            .withLayer()
            .setListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    overlay.alpha = 1f
                    overlay.translationX = 0f
                }
            })
            .start()
    }

    /** Animates an overlay container sliding out and hides it when finished. */
    @JvmStatic
    fun hideOverlay(overlay: View?) {
        if (overlay == null || overlay.visibility == View.GONE) return
        overlay.animate().cancel()
        overlay.animate()
            .alpha(0f)
            .translationX(dp(overlay, SLIDE_DISTANCE_DP))
            .setDuration(DURATION_SUBPAGE_BACK.toLong())
            .setInterpolator(EMPHASIZED)
            .withLayer()
            .setListener(object : AnimatorListenerAdapter() {
                private var canceled = false

                override fun onAnimationCancel(animation: Animator) {
                    canceled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!canceled) {
                        overlay.visibility = View.GONE
                        overlay.alpha = 1f
                        overlay.translationX = 0f
                    }
                }
            })
            .start()
    }

    /** Smooths expand/collapse and row changes without tearing down the parent container. */
    @JvmStatic
    fun beginLayoutTransition(container: ViewGroup?) {
        if (container == null || !container.isLaidOut) return
        val transition = AutoTransition()
        transition.duration = 180L
        transition.interpolator = EMPHASIZED
        TransitionManager.beginDelayedTransition(container, transition)
    }

    /** Installs emphasized ViewPager scrolling and temporary hardware layers during page slides. */
    @JvmStatic
    fun configureViewPager(pager: ViewPager?, pages: Array<View?>?) {
        if (pager == null) return
        try {
            val scrollerField = ViewPager::class.java.getDeclaredField("mScroller")
            scrollerField.isAccessible = true
            scrollerField.set(pager, FixedDurationScroller(pager.context, DURATION_TAB_SLIDE))
        } catch (_: ReflectiveOperationException) {
            // Fallback safely to ViewPager's default Scroller if field visibility changes.
        }
        pager.setPageTransformer(false) { page, position ->
            val absPos = abs(position)
            page.alpha = if (absPos >= 1f) 1f else 0.90f + 0.10f * (1f - absPos)
        }
        pager.addOnPageChangeListener(object : ViewPager.SimpleOnPageChangeListener() {
            override fun onPageScrollStateChanged(state: Int) {
                val layer = if (state == ViewPager.SCROLL_STATE_IDLE) View.LAYER_TYPE_NONE else View.LAYER_TYPE_HARDWARE
                if (pages == null) return
                for (page in pages) {
                    if (page != null && page.layerType != layer) {
                        page.setLayerType(layer, null)
                    }
                }
            }
        })
    }

    @JvmStatic
    @Suppress("DEPRECATION")
    fun applyFadeTransition(activity: Activity?) {
        activity?.overridePendingTransition(R.anim.fade_cross_enter, R.anim.fade_cross_exit)
    }

    private class FixedDurationScroller(context: Context, private val durationMs: Int) : Scroller(context, EMPHASIZED) {
        override fun startScroll(startX: Int, startY: Int, dx: Int, dy: Int) {
            super.startScroll(startX, startY, dx, dy, durationMs)
        }

        override fun startScroll(startX: Int, startY: Int, dx: Int, dy: Int, duration: Int) {
            super.startScroll(startX, startY, dx, dy, durationMs)
        }
    }
}
