package net.ryuya_dev.appbatterytools

import android.content.Intent
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textview.MaterialTextView

/** 画面表示時と手動更新時に一覧を取得し、その後は通知のあった対象だけを更新する。 */
class MainActivity : AppCompatActivity() {
    private lateinit var tabs: SettingsTabs
    private lateinit var zombieTab: ZombieTabController
    private var zombieTabIndex = -1
    private val statuses = linkedMapOf<String, MaterialTextView>()
    private val protectionWarnings = mutableMapOf<String, MaterialTextView>()
    private var guardBannerCard: View? = null
    private var guardBannerText: MaterialTextView? = null
    private val settings by lazy { getSharedPreferences("settings", 0) }
    private val main = Handler(Looper.getMainLooper())
    private val worker = BackgroundExecutors.serial("BatteryStatus")
    private val blocked = mutableSetOf<String>()
    private var screenGeneration = 0
    private var visible = false
    private val statusEvents =
        object : ContentObserver(main) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                val name = uri?.lastPathSegment ?: return
                if (visible && name in statuses) refresh(name)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = Ui.root(this, getString(R.string.app_name))
        tabs = SettingsTabs(this, root, savedInstanceState)
        val apps = tabs.page(R.string.tab_apps)
        // 全体スイッチを画面の先頭に配置する。
        val master = Ui.card(apps, hero = true)
        switch(master, Targets.Option("enabled", R.string.enable_module), hero = true)
        master.addView(
            Ui.text(this, getString(R.string.setup)).apply {
                setTextColor(
                    MaterialColors.getColor(
                        this,
                        com.google.android.material.R.attr.colorOnPrimaryContainer,
                    ),
                )
            },
        )
        // アプリ名を見出しにして設定をまとめる。
        for (target in Targets.all) {
            Ui.section(apps, targetTitle(target))
            val card = Ui.card(apps)
            val warning = Ui.text(this, "", title = true).apply { visibility = View.GONE }
            protectionWarnings[target.packageName] = warning
            card.addView(warning)
            target.options.forEachIndexed { i, option ->
                if (i > 0) Ui.divider(card)
                switch(card, option)
            }
            card.addView(Ui.text(this, getString(target.detail)))
        }
        apps.addView(footnote(getString(R.string.restart_hint)))

        val diagnostics = tabs.page(R.string.tab_status)
        // 更新ボタンを診断ページの先頭に置く。
        diagnostics.addView(
            MaterialButton(this).apply {
                setText(R.string.refresh)
                minHeight = (52 * resources.displayMetrics.density).toInt()
                setOnClickListener { refresh() }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
        diagnostics.addView(
            MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle,
                )
                .apply {
                    setText(R.string.reset_guard_and_cache)
                    minHeight = (48 * resources.displayMetrics.density).toInt()
                    setOnClickListener { resetGuardAndCache() }
                },
            LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = (8 * resources.displayMetrics.density).toInt()
            },
        )
        val bannerBox = Ui.card(diagnostics, hero = true)
        guardBannerCard = bannerBox.parent as? View
        guardBannerCard?.visibility = View.GONE
        guardBannerText =
            Ui.text(this, "").apply {
                setTextColor(
                    MaterialColors.getColor(
                        this,
                        com.google.android.material.R.attr.colorOnPrimaryContainer,
                    ),
                )
            }
        bannerBox.addView(guardBannerText)
        for (target in Targets.all) {
            Ui.section(diagnostics, targetTitle(target))
            val panel = Ui.card(diagnostics)
            val view =
                Ui.text(this, "").apply {
                    setTextIsSelectable(true)
                    androidx.core.widget.TextViewCompat.setTextAppearance(
                        this,
                        com.google.android.material.R.style.TextAppearance_Material3_BodyMedium,
                    )
                    setTextColor(
                        MaterialColors.getColor(
                            this,
                            com.google.android.material.R.attr.colorOnSurface,
                        ),
                    )
                    setLineSpacing(4 * resources.displayMetrics.density, 1f)
                }
            statuses[target.packageName] = view
            panel.addView(view)
        }
        diagnostics.addView(footnote(getString(R.string.discovery_detail)))

        val zombiesPage = tabs.page(R.string.tab_zombies)
        zombieTabIndex = tabs.tabs.tabCount - 1
        zombieTab = ZombieTabController(this, zombiesPage)
        tabs.tabs.addOnTabSelectedListener(
            object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
                override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                    if (tab.position == zombieTabIndex) zombieTab.ensureInitialScan()
                }

                override fun onTabUnselected(
                    tab: com.google.android.material.tabs.TabLayout.Tab?,
                ) {}

                override fun onTabReselected(
                    tab: com.google.android.material.tabs.TabLayout.Tab?,
                ) {}
            },
        )

        val about = tabs.page(R.string.tab_about)
        Ui.section(about, getString(R.string.tab_about), first = true)
        addMaterialYouCard(about)
        val startup = Ui.card(about)
        startup.addView(
            MaterialSwitch(this).apply {
                setText(R.string.start_on_boot)
                Ui.styleSwitch(this)
                isChecked = BootSettings.enabled(this@MainActivity)
                setOnCheckedChangeListener { _, checked ->
                    BootSettings.setEnabled(this@MainActivity, checked)
                }
            },
        )
        startup.addView(Ui.text(this, getString(R.string.start_on_boot_detail)))
        Ui.section(about, getString(R.string.app_name))
        val info = Ui.card(about)
        info.addView(
            Ui.text(this, getString(R.string.version, BuildConfig.VERSION_NAME), true),
        )
        info.addView(Ui.text(this, getString(R.string.support)))
        Ui.divider(info)
        info.addView(
            MaterialButton(
                    this,
                    null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle,
                )
                .apply {
                    setText(R.string.legal_title)
                    minHeight = (48 * resources.displayMetrics.density).toInt()
                    setOnClickListener {
                        startActivity(Intent(this@MainActivity, LicensesActivity::class.java))
                    }
                },
            LinearLayout.LayoutParams(-1, -2),
        )
        tabs.restore()
        if (tabs.tabs.selectedTabPosition == zombieTabIndex) {
            zombieTab.ensureInitialScan()
        }
    }

    private fun targetTitle(target: Targets.Target): String =
        when (target.packageName) {
            Targets.WINDOWS -> getString(R.string.windows_name)
            Targets.KEIKYU -> getString(R.string.keikyu_name)
            Targets.SESAME -> getString(R.string.sesame_name)
            Targets.WEATHER -> getString(R.string.weather_name)
            Targets.SEAD -> getString(R.string.sead_name)
            Targets.SYSTEMUI -> getString(R.string.secure_folder_microg_name)
            else -> target.name
        }

    private fun footnote(value: String) =
        Ui.text(this, value).apply {
            androidx.core.widget.TextViewCompat.setTextAppearance(
                this,
                com.google.android.material.R.style.TextAppearance_Material3_BodySmall,
            )
            setTextColor(
                MaterialColors.getColor(
                    this,
                    com.google.android.material.R.attr.colorOnSurfaceVariant,
                ),
            )
            val d = resources.displayMetrics.density
            setPadding((8 * d).toInt(), (16 * d).toInt(), (8 * d).toInt(), 0)
        }

    private fun switch(parent: LinearLayout, option: Targets.Option, hero: Boolean = false) {
        parent.addView(
            MaterialSwitch(this).apply {
                setText(option.label)
                Ui.styleSwitch(this, hero)
                isChecked = settings.getBoolean(option.key, option.defaultEnabled)
                setOnCheckedChangeListener { _, checked ->
                    settings.edit().putBoolean(option.key, checked).apply()
                    worker.execute {
                        runCatching {
                            contentResolver.call(
                                ModuleProvider.URI,
                                "notify_settings",
                                option.key,
                                null,
                            )
                        }
                            .onFailure { Log.w("AppBatteryTools", "設定変更を通知できませんでした", it) }
                    }
                }
            },
            LinearLayout.LayoutParams(-1, -2),
        )
    }

    override fun onStart() {
        super.onStart()
        visible = true
        contentResolver.registerContentObserver(ModuleProvider.DISCOVERY_URI, true, statusEvents)
        contentResolver.registerContentObserver(ModuleProvider.DIAGNOSTIC_URI, true, statusEvents)
        refresh(grant = true)
    }

    override fun onStop() {
        visible = false
        screenGeneration++
        contentResolver.unregisterContentObserver(statusEvents)
        super.onStop()
    }

    private fun resetGuardAndCache() {
        val expected = screenGeneration
        worker.execute {
            val accepted = runCatching {
                contentResolver.call(ModuleProvider.URI, "reset", null, null) != null
            }
                .getOrDefault(false)
            main.post {
                if (!visible || expected != screenGeneration) return@post
                Toast.makeText(
                        this,
                        if (accepted) R.string.reset_guard_done else R.string.reset_guard_failed,
                        Toast.LENGTH_SHORT,
                    )
                    .show()
            }
        }
    }

    private fun refresh(name: String? = null, grant: Boolean = false) {
        val expected = screenGeneration
        worker.execute {
            val batch =
                try {
                    val extras = if (grant) Bundle().apply { putBoolean("grant", true) } else null
                    contentResolver.call(
                        ModuleProvider.URI,
                        if (name == null) "statuses" else "updates",
                        name,
                        extras,
                    )
                } catch (error: Exception) {
                    Log.w("AppBatteryTools", "診断情報の取得に失敗しました", error)
                    null
                } ?: return@execute
            main.post {
                if (visible && expected == screenGeneration) render(batch)
            }
        }
    }

    private fun render(batch: Bundle) {
        for (name in batch.keySet()) {
            val target = Targets.find(name) ?: continue
            val result = batch.getBundle(name) ?: continue
            val status = statuses.getValue(name)
            val warning = protectionWarnings.getValue(name)
            val protection = Protection.fromState(result.getString("discovery"))
            if (protection != null) {
                blocked.remove(name)
                val message = getString(Ui.protectionMessage(protection))
                warning.text = message
                warning.visibility = View.VISIBLE
                status.text = message
                continue
            }
            warning.visibility = View.GONE
            val hostState = result.getString("hostState")
            if (hostState == "guard_blocked") blocked.add(name) else blocked.remove(name)
            fun state(value: String?) =
                getString(
                    when (value) {
                        "ready" -> R.string.state_ready
                        "interrupted_limit" -> R.string.state_interrupted_limit
                        "preparing",
                        "waiting",
                        "interrupted" -> R.string.state_preparing
                        "active" -> R.string.state_active
                        "cleanup_partial" -> R.string.state_cleanup_partial
                        "wifi_paused" -> R.string.state_wifi_paused
                        "bg_paused" -> R.string.state_ble_bg_paused
                        "ble_blocked" -> R.string.state_ble_blocked
                        "wifi_active" -> R.string.state_wifi_active
                        "removal_requested" -> R.string.state_removed
                        "suppressed" -> R.string.state_suppressed
                        "disabled" -> R.string.state_disabled
                        "not_ready" -> R.string.state_restart
                        "not_installed_or_untrusted" -> R.string.state_absent
                        "guard_blocked" -> R.string.state_guard_blocked
                        "error",
                        "failed",
                        "native-unavailable",
                        "corrupt",
                        "unsupported" -> R.string.state_unsupported
                        else -> R.string.state_waiting
                    },
                )
            if (target.packageName == Targets.DIGIPOLICE)
                status.text =
                    getString(
                        R.string.status_format,
                        state(result.getString("discovery")),
                        state(hostState),
                        result.getInt("released"),
                        result.getString("error").orEmpty(),
                    )
            else
                status.text =
                    getString(
                        R.string.extra_status_format,
                        state(result.getString("discovery")),
                        state(hostState),
                        result.getString("error").orEmpty(),
                    )
            if (target.packageName == Targets.DIGIPOLICE && result.getBoolean("ready")) {
                status.append(
                    "\n" +
                        getString(
                            if (result.getString("area_guard") == "reviewed") R.string.flag_ready
                            else R.string.flag_unreviewed,
                        ),
                )
            }
        }
        val blockedTargets = Targets.all.filter { it.packageName in blocked }.map(::targetTitle)
        val banner = guardBannerCard
        val bannerText = guardBannerText
        if (banner != null && bannerText != null) {
            if (blockedTargets.isNotEmpty()) {
                bannerText.text =
                    getString(R.string.guard_blocked_summary, blockedTargets.joinToString(", "))
                banner.visibility = View.VISIBLE
            } else {
                banner.visibility = View.GONE
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        tabs.save(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        worker.shutdown()
        main.removeCallbacksAndMessages(null)
        if (::zombieTab.isInitialized) zombieTab.destroy()
        super.onDestroy()
    }
}
