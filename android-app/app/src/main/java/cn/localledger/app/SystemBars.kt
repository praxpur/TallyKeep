package cn.localledger.app

import android.view.View
import android.widget.LinearLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.max

object SystemBars {

    @JvmStatic
    fun applyWithBottomNavigation(root: LinearLayout?, navigationInset: View?) {
        if (root == null) return
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val bottom = max(bars.bottom, ime.bottom)
            val l = baseLeft + bars.left
            val t = baseTop + bars.top
            val r = baseRight + bars.right
            if (view.paddingLeft != l || view.paddingTop != t || view.paddingRight != r || view.paddingBottom != 0) {
                view.setPadding(l, t, r, 0)
            }
            if (navigationInset != null) {
                val params = navigationInset.layoutParams
                if (params != null && params.height != bottom) {
                    params.height = bottom
                    navigationInset.layoutParams = params
                }
            }
            insets
        }
        requestInsets(root)
    }

    @JvmStatic
    fun apply(root: View?) {
        if (root == null) return
        val baseLeft = root.paddingLeft
        val baseTop = root.paddingTop
        val baseRight = root.paddingRight
        val baseBottom = root.paddingBottom
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
            val l = baseLeft + bars.left
            val t = baseTop + bars.top
            val r = baseRight + bars.right
            val b = baseBottom + max(bars.bottom, ime.bottom)
            if (view.paddingLeft != l || view.paddingTop != t || view.paddingRight != r || view.paddingBottom != b) {
                view.setPadding(l, t, r, b)
            }
            insets
        }
        requestInsets(root)
    }

    private fun requestInsets(view: View) {
        if (view.isAttachedToWindow) {
            ViewCompat.requestApplyInsets(view)
        } else {
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    v.removeOnAttachStateChangeListener(this)
                    ViewCompat.requestApplyInsets(v)
                }

                override fun onViewDetachedFromWindow(v: View) {}
            })
        }
    }
}
