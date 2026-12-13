package cn.localledger.app

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

/** Bilingual brand header shared by the home and accounts drawers. */
object DrawerBrandHelper {
    private val SONGTI_PATHS = arrayOf(
        "/system/fonts/NotoSerifCJK-Regular.ttc",
        "/system/fonts/SourceHanSerifCN-Regular.otf",
        "/system/fonts/NotoSerifCJKsc-Regular.otf",
        "/system/fonts/DroidSerif-Regular.ttf"
    )

    private var cachedSongti: Typeface? = null

    @JvmStatic
    fun songtiTypeface(): Typeface {
        cachedSongti?.let { return it }
        var base = Typeface.SERIF
        for (path in SONGTI_PATHS) {
            try {
                val f = File(path)
                if (f.isFile && f.canRead()) {
                    base = Typeface.createFromFile(f)
                    break
                }
            } catch (_: Throwable) {
            }
        }
        val resolved = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                Typeface.create(base, 500, false)
            } else {
                Typeface.create(base, Typeface.NORMAL)
            }
        } catch (_: Throwable) {
            Typeface.SERIF
        }
        cachedSongti = resolved
        return resolved
    }

    @JvmStatic
    fun createHeader(
        context: Context,
        text: Int,
        muted: Int,
        dark: Boolean,
        subtitleView: TextView?
    ): View {
        val density = context.resources.displayMetrics.density
        val dp10 = (10 * density).roundToInt()
        val dp12 = (12 * density).roundToInt()
        val dp16 = (16 * density).roundToInt()
        val dp24 = (24 * density).roundToInt()
        val dp40 = (40 * density).roundToInt()
        val dp48 = (48 * density).roundToInt()

        val container = LinearLayout(context)
        container.orientation = LinearLayout.VERTICAL
        container.setPadding(dp24, dp40, dp24, dp12)

        val titleRow = LinearLayout(context)
        titleRow.orientation = LinearLayout.HORIZONTAL
        titleRow.gravity = Gravity.CENTER_VERTICAL

        val mark = ImageView(context)
        mark.setImageResource(R.mipmap.ic_launcher)
        mark.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val markParams = LinearLayout.LayoutParams(dp48, dp48)
        markParams.marginEnd = dp12
        titleRow.addView(mark, markParams)

        val wordmark = LinearLayout(context)
        wordmark.orientation = LinearLayout.VERTICAL
        titleRow.addView(wordmark, LinearLayout.LayoutParams(0, -2, 1f))

        val brand = TextView(context)
        brand.setText(R.string.brand_chinese)
        brand.textSize = 26f
        brand.setTextColor(text)
        brand.typeface = songtiTypeface()
        brand.letterSpacing = 0.08f
        brand.includeFontPadding = false
        wordmark.addView(brand)

        val english = TextView(context)
        english.setText(R.string.brand_english)
        english.textSize = 13f
        english.setTextColor(muted)
        english.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        english.isSingleLine = true
        english.ellipsize = TextUtils.TruncateAt.END
        wordmark.addView(english)

        container.addView(titleRow)

        if (subtitleView != null) {
            subtitleView.textSize = 13f
            subtitleView.setTextColor((muted and 0x00FFFFFF) or 0xCC000000.toInt())
            subtitleView.setPadding(0, dp10, 0, 0)
            container.addView(subtitleView)
        }

        val divider = View(context)
        divider.setBackgroundColor(if (dark) 0x1AFFFFFF else 0x14000000)
        val divLp = LinearLayout.LayoutParams(-1, max(1, density.roundToInt()))
        divLp.topMargin = dp16
        container.addView(divider, divLp)

        return container
    }
}
