package net.ryuya_dev.appbatterytools

import android.content.Context
import android.content.res.ColorStateList
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import com.google.android.material.R as M
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.MaterialColors
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textview.MaterialTextView

/**
 * Shared visual language: quiet surface, primary-coloured section labels, borderless grouped
 * containers with hairline dividers, and a single tonal "hero" for the master switch.
 */
internal object Ui {
    fun Context.dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    fun Context.color(attr: Int) = MaterialColors.getColor(this, attr, "Ui")

    /** Keeps line length readable on landscape/tablet by centring a ≤640dp column. */
    fun Context.sidePadding() = dp(maxOf(16, (resources.configuration.screenWidthDp - 640) / 2))

    fun root(activity: AppCompatActivity, title: String): LinearLayout {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        val root =
            LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(activity.color(M.attr.colorSurface))
            }
        activity.setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
                )
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        root.addView(
            MaterialToolbar(activity).apply {
                this.title = title
                setTitleTextAppearance(activity, M.style.TextAppearance_Material3_HeadlineSmall)
            },
        )
        return root
    }

    /** Titles: TitleMedium on-surface. Body: BodyMedium on-surface-variant with air. */
    fun text(context: Context, value: CharSequence, title: Boolean = false) =
        MaterialTextView(context).apply {
            text = value
            setTextAppearance(
                if (title) M.style.TextAppearance_Material3_TitleMedium
                else M.style.TextAppearance_Material3_BodyMedium,
            )
            setTextColor(
                context.color(if (title) M.attr.colorOnSurface else M.attr.colorOnSurfaceVariant),
            )
            if (!title) setLineSpacing(context.dp(2).toFloat(), 1f)
            setPadding(0, context.dp(4), 0, context.dp(4))
        }

    /** Small primary label that introduces a group. */
    fun section(parent: LinearLayout, value: CharSequence, first: Boolean = false) {
        val c = parent.context
        parent.addView(
            MaterialTextView(c).apply {
                text = value
                setTextAppearance(M.style.TextAppearance_Material3_LabelLarge)
                setTextColor(c.color(androidx.appcompat.R.attr.colorPrimary))
                letterSpacing = 0.04f
                ViewCompat.setAccessibilityHeading(this, true)
                setPadding(c.dp(4), c.dp(if (first) 4 else 24), c.dp(4), c.dp(10))
            },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    /** Borderless grouped container. */
    fun card(parent: LinearLayout, hero: Boolean = false): LinearLayout {
        val c = parent.context
        val card =
            MaterialCardView(c).apply {
                radius = c.dp(22).toFloat()
                cardElevation = 0f
                strokeWidth = 0
                setCardBackgroundColor(
                    c.color(
                        if (hero) M.attr.colorPrimaryContainer
                        else M.attr.colorSurfaceContainerHigh,
                    ),
                )
            }
        val box =
            LinearLayout(c).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(c.dp(20), c.dp(12), c.dp(20), c.dp(16))
            }
        card.addView(box)
        parent.addView(card, LinearLayout.LayoutParams(-1, -2))
        return box
    }

    fun divider(parent: LinearLayout) {
        val c = parent.context
        parent.addView(
            MaterialDivider(c),
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = c.dp(6)
                bottomMargin = c.dp(6)
            },
        )
    }

    /** Switch rows: readable label in both enabled and disabled states. */
    fun styleSwitch(switch: MaterialSwitch, hero: Boolean = false) {
        val c = switch.context
        switch.setTextAppearance(
            if (hero) M.style.TextAppearance_Material3_TitleLarge
            else M.style.TextAppearance_Material3_BodyLarge,
        )
        val on = c.color(if (hero) M.attr.colorOnPrimaryContainer else M.attr.colorOnSurface)
        switch.setTextColor(
            ColorStateList(
                arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
                intArrayOf(c.color(M.attr.colorOnSurfaceVariant), on),
            ),
        )
        switch.switchPadding = c.dp(16)
        switch.minHeight = c.dp(if (hero) 64 else 56)
    }
}
