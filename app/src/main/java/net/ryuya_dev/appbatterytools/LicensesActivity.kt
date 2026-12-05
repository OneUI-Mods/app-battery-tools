package net.ryuya_dev.appbatterytools

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import net.ryuya_dev.appbatterytools.Ui.dp
import net.ryuya_dev.appbatterytools.Ui.sidePadding
import org.json.JSONArray
import org.json.JSONObject

/** Searchable library cards open a separate license page instead of one giant text dump. */
class LicensesActivity : AppCompatActivity() {
    private var selectedLibraryId: String? = null
    private val detailBack =
        object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() = catalog()
        }
    private var licenseQuery = ""
    private val libraries by lazy {
        val list =
            assets.open("legal/libraries.json").bufferedReader().use { JSONArray(it.readText()) }
        (0 until list.length()).map(list::getJSONObject)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        licenseQuery = savedInstanceState?.getString("licenseQuery").orEmpty()
        onBackPressedDispatcher.addCallback(this, detailBack)
        val savedId = savedInstanceState?.getString("selectedLicenseId")
        val library = savedId?.let { id -> libraries.firstOrNull { it.getString("id") == id } }
        if (library == null) catalog() else detail(library)
    }

    private fun page(title: String): LinearLayout {
        val root = Ui.root(this, title)
        (root.getChildAt(0) as MaterialToolbar).apply {
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationContentDescription(R.string.back)
            setNavigationOnClickListener { if (selectedLibraryId != null) catalog() else finish() }
        }
        return root
    }

    private fun catalog() {
        selectedLibraryId = null
        detailBack.isEnabled = false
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
        val search =
            TextInputEditText(field.context).apply {
                isSingleLine = true
                setText(licenseQuery)
            }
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
            licenseQuery = query
            val matches = libraries.filter { library ->
                listOf("title", "id", "version", "license").any {
                    library.optString(it).contains(query.trim(), ignoreCase = true)
                }
            }
            if (matches.isEmpty()) {
                body.addView(
                    Ui.text(this, getString(R.string.legal_no_matching_libraries)).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(24), 0, dp(24))
                    },
                )
                return
            }
            val group = Ui.card(body)
            matches.forEachIndexed { index, library ->
                if (index > 0) Ui.divider(group)
                val title = library.getString("title")
                val version =
                    if (library.optString("id") == "project") BuildConfig.VERSION_NAME
                    else library.optString("version")
                val row =
                    LinearLayout(this).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(56)
                        setPaddingRelative(0, dp(12), 0, dp(12))
                        val ripple = android.util.TypedValue()
                        if (
                            theme.resolveAttribute(
                                android.R.attr.selectableItemBackground,
                                ripple,
                                true,
                            )
                        ) {
                            setBackgroundResource(ripple.resourceId)
                        }
                        setOnClickListener { detail(library) }
                    }
                val labels =
                    LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(Ui.text(this@LicensesActivity, title, true))
                        addView(
                            Ui.text(
                                this@LicensesActivity,
                                listOf(version, library.getString("license"))
                                    .filter(String::isNotBlank)
                                    .joinToString(" · "),
                            ),
                        )
                    }
                row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(
                    Ui.text(this, "›").apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    },
                    LinearLayout.LayoutParams(dp(24), -2),
                )
                group.addView(row, LinearLayout.LayoutParams(-1, -2))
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
        filter(licenseQuery)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("licenseQuery", licenseQuery)
        outState.putString("selectedLicenseId", selectedLibraryId)
        super.onSaveInstanceState(outState)
    }

    private fun detail(library: JSONObject) {
        selectedLibraryId = library.getString("id")
        detailBack.isEnabled = true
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
                setLineSpacing(dp(4).toFloat(), 1f)
            },
        )
        root.addView(
            NestedScrollView(this).apply {
                id = R.id.license_document_scroll
                addView(body)
            },
        )
    }
}
