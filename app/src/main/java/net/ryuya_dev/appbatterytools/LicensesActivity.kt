package net.ryuya_dev.appbatterytools

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import net.ryuya_dev.appbatterytools.Ui.dp
import net.ryuya_dev.appbatterytools.Ui.sidePadding
import org.json.JSONArray
import org.json.JSONObject

/** Searchable library cards open a separate license page instead of one giant text dump. */
class LicensesActivity : AppCompatActivity() {
    private var detailed = false
    private val libraries by lazy {
        val list =
            assets.open("legal/libraries.json").bufferedReader().use { JSONArray(it.readText()) }
        (0 until list.length()).map(list::getJSONObject)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (detailed) catalog() else finish()
                }
            },
        )
        catalog()
    }

    private fun page(title: String): LinearLayout {
        val root = Ui.root(this, title)
        (root.getChildAt(0) as MaterialToolbar).apply {
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationContentDescription(R.string.back)
            setNavigationOnClickListener { if (detailed) catalog() else finish() }
        }
        return root
    }

    private fun catalog() {
        detailed = false
        val root = page(getString(R.string.legal_title))
        val side = sidePadding()
        val field =
            TextInputLayout(this).apply {
                setHint(R.string.legal_search)
                endIconMode = TextInputLayout.END_ICON_CLEAR_TEXT
                boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
                val r = dp(16).toFloat()
                setBoxCornerRadii(r, r, r, r)
            }
        val search = TextInputEditText(field.context).apply { isSingleLine = true }
        field.addView(search)
        root.addView(
            field,
            LinearLayout.LayoutParams(-1, -2).apply {
                marginStart = side
                marginEnd = side
                topMargin = dp(4)
                bottomMargin = dp(8)
            },
        )
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(side, dp(12), side, dp(32))
            }
        root.addView(
            NestedScrollView(this).apply { addView(body) },
            LinearLayout.LayoutParams(-1, 0, 1f),
        )
        fun filter(query: String) {
            body.removeAllViews()
            var group: LinearLayout? = null
            for (library in libraries) if (library.toString().contains(query, ignoreCase = true)) {
                val card = group?.also { Ui.divider(it) } ?: Ui.card(body).also { group = it }
                card.addView(Ui.text(this, library.getString("title"), true))
                card.addView(
                    Ui.text(
                        this,
                        (if (library.optString("id") == "project") BuildConfig.VERSION_NAME
                        else library.optString("version")) + " · " + library.getString("license"),
                    ),
                )
                card.addView(
                    MaterialButton(
                            this,
                            null,
                            com.google.android.material.R.attr.materialButtonOutlinedStyle,
                        )
                        .apply {
                            setText(R.string.legal_open)
                            minHeight = dp(48)
                            setOnClickListener { detail(library) }
                        },
                    LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(4) },
                )
            }
        }
        search.addTextChangedListener(
            object : TextWatcher {
                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int,
                ) {}

                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    filter(s?.toString().orEmpty())
                }

                override fun afterTextChanged(s: Editable?) {}
            },
        )
        filter("")
    }

    private fun detail(library: JSONObject) {
        detailed = true
        val root = page(library.getString("title"))
        (root.getChildAt(0) as MaterialToolbar).setNavigationOnClickListener { catalog() }
        val body =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(sidePadding(), dp(12), sidePadding(), dp(32))
            }
        val license = assets.open(library.getString("asset")).bufferedReader().use { it.readText() }
        val notice =
            library.optString("notice").let { value ->
                if (value.startsWith("legal/"))
                    assets.open(value).bufferedReader().use { it.readText() }
                else value
            }
        body.addView(
            Ui.text(this, notice + "\n\n" + license).apply {
                setTextIsSelectable(true)
            },
        )
        root.addView(NestedScrollView(this).apply { addView(body) })
    }
}
