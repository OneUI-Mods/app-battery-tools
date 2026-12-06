package net.ryuya_dev.appbatterytools

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import com.google.android.material.R as M
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.textview.MaterialTextView
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 「ゾンビ」タブのUI制御クラス。 root（su）によるオンデマンドスキャンで重複残留・親アプリ不在のShizuku/rootサービスや
 * Defunctプロセスを一覧表示し、個別および一括でのタスクキルを提供する。
 */
internal class ZombieTabController(
    private val context: Context,
    private val page: LinearLayout,
) {
    private val main = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private val destroyed = AtomicBoolean(false)
    private val busy = AtomicBoolean(false)

    private val summaryTitle: MaterialTextView
    private val summaryDetail: MaterialTextView
    private val feedbackView: MaterialTextView
    private val scanButton: MaterialButton
    private val killAllButton: MaterialButton
    private val listContainer: LinearLayout

    private var lastReport: ZombieScanReport? = null
    private var scannedOnce = false

    init {
        val density = context.resources.displayMetrics.density
        val buttonHeight = (52 * density).toInt()
        val gap = (10 * density).toInt()

        // ヒーローカード: 検知件数と解放可能メモリ量を表示する。
        val hero = Ui.card(page, hero = true)
        val onHero =
            MaterialColors.getColor(context, M.attr.colorOnPrimaryContainer, "ZombieTabController")
        summaryTitle =
            Ui.text(context, context.getString(R.string.zombie_ready_title), title = true).apply {
                setTextColor(onHero)
            }
        summaryDetail =
            Ui.text(context, context.getString(R.string.zombie_ready_detail)).apply {
                setTextColor(onHero)
            }
        hero.addView(summaryTitle)
        hero.addView(summaryDetail)

        // 操作ボタン群: スキャンボタンとゾンビ一括タスクキルボタン。
        val actions =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, (12 * density).toInt(), 0, 0)
            }
        scanButton =
            MaterialButton(context).apply {
                setText(R.string.zombie_scan)
                minHeight = buttonHeight
                setOnClickListener { scan() }
            }
        actions.addView(scanButton, LinearLayout.LayoutParams(-1, -2))

        killAllButton =
            MaterialButton(context, null, M.attr.materialButtonTonalStyle).apply {
                setText(R.string.zombie_kill_all_empty)
                minHeight = buttonHeight
                visibility = View.GONE
                setOnClickListener {
                    val targets = lastReport?.killableZombies?.map { it.process }.orEmpty()
                    if (targets.isNotEmpty()) kill(targets)
                }
            }
        actions.addView(
            killAllButton,
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = gap },
        )
        page.addView(actions, LinearLayout.LayoutParams(-1, -2))

        feedbackView =
            Ui.text(context, "").apply {
                visibility = View.GONE
                setPadding((4 * density).toInt(), (8 * density).toInt(), (4 * density).toInt(), 0)
            }
        page.addView(feedbackView, LinearLayout.LayoutParams(-1, -2))

        listContainer =
            LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
            }
        page.addView(listContainer, LinearLayout.LayoutParams(-1, -2))

        page.addView(
            Ui.text(context, context.getString(R.string.zombie_footnote)).apply {
                androidx.core.widget.TextViewCompat.setTextAppearance(
                    this,
                    M.style.TextAppearance_Material3_BodySmall,
                )
                setTextColor(
                    MaterialColors.getColor(
                        context,
                        M.attr.colorOnSurfaceVariant,
                        "ZombieTabController",
                    ),
                )
                setPadding((8 * density).toInt(), (16 * density).toInt(), (8 * density).toInt(), 0)
            },
        )
    }

    /** タブが開かれた初回のみ自動スキャンする（不要な常駐・バックグラウンド実行を避ける）。 */
    fun ensureInitialScan() {
        if (!scannedOnce) {
            scannedOnce = true
            scan()
        }
    }

    /** プロセス一覧をスキャンしてUIを更新する。 */
    fun scan(clearFeedback: Boolean = true) {
        if (destroyed.get() || !busy.compareAndSet(false, true)) return
        scannedOnce = true
        if (clearFeedback) showFeedback(null)
        setBusyUi(true, context.getString(R.string.zombie_scanning))

        executor.execute {
            val result = RootProcessManager.scan()
            main.post {
                if (destroyed.get()) return@post
                busy.set(false)
                setBusyUi(false, null)
                renderScanResult(result)
            }
        }
    }

    /** 指定したプロセスをタスクキルし、直後に再スキャンして結果を反映する。 */
    private fun kill(targets: List<ProcessEntry>) {
        if (destroyed.get() || targets.isEmpty() || !busy.compareAndSet(false, true)) return
        setBusyUi(true, context.getString(R.string.zombie_killing))

        executor.execute {
            val killResult = RootProcessManager.killProcesses(targets)
            val rescan = RootProcessManager.scan()
            main.post {
                if (destroyed.get()) return@post
                busy.set(false)
                setBusyUi(false, null)
                val message =
                    when {
                        killResult.rootUnavailable ->
                            context.getString(R.string.zombie_root_required_title)
                        killResult.failedPids.isEmpty() ->
                            context.getString(
                                R.string.zombie_kill_success,
                                killResult.killedPids.size,
                            )
                        else ->
                            context.getString(
                                R.string.zombie_kill_partial,
                                killResult.killedPids.size,
                                killResult.failedPids.size,
                            )
                    }
                showFeedback(message)
                renderScanResult(rescan)
            }
        }
    }

    private fun setBusyUi(working: Boolean, statusMessage: String?) {
        scanButton.isEnabled = !working
        killAllButton.isEnabled = !working
        if (working && statusMessage != null) {
            summaryTitle.text = statusMessage
        }
    }

    private fun showFeedback(message: String?) {
        if (message.isNullOrBlank()) {
            feedbackView.text = ""
            feedbackView.visibility = View.GONE
        } else {
            feedbackView.text = message
            feedbackView.visibility = View.VISIBLE
        }
    }

    private fun renderScanResult(result: RootProcessManager.ScanResult) {
        listContainer.removeAllViews()
        when (result) {
            is RootProcessManager.ScanResult.RootUnavailable -> {
                lastReport = null
                summaryTitle.text = context.getString(R.string.zombie_root_required_title)
                summaryDetail.text = context.getString(R.string.zombie_root_required_detail)
                killAllButton.visibility = View.GONE
            }
            is RootProcessManager.ScanResult.Error -> {
                lastReport = null
                summaryTitle.text = context.getString(R.string.zombie_scan_error_title)
                summaryDetail.text =
                    context.getString(R.string.zombie_scan_error_detail, result.detail)
                killAllButton.visibility = View.GONE
            }
            is RootProcessManager.ScanResult.Success -> {
                val report = result.report
                lastReport = report
                val killableCount = report.killableZombies.size
                if (report.zombies.isEmpty()) {
                    summaryTitle.text = context.getString(R.string.zombie_none_title)
                } else {
                    summaryTitle.text =
                        context.getString(
                            R.string.zombie_found_title,
                            report.zombies.size,
                            ZombieProcessDetector.formatMemoryKb(report.totalZombieRssKb),
                        )
                }
                summaryDetail.text =
                    context.getString(
                        R.string.zombie_summary_counts,
                        report.totalProcesses,
                        report.activeHelpers.size,
                    )

                if (killableCount > 0) {
                    killAllButton.visibility = View.VISIBLE
                    killAllButton.isEnabled = true
                    killAllButton.text = context.getString(R.string.zombie_kill_all, killableCount)
                } else {
                    killAllButton.visibility = View.GONE
                }

                renderZombieSection(report.zombies)
                renderHelperSection(report.activeHelpers)
            }
        }
    }

    private fun renderZombieSection(zombies: List<ZombieCandidate>) {
        Ui.section(listContainer, context.getString(R.string.zombie_section_detected))
        val card = Ui.card(listContainer)
        if (zombies.isEmpty()) {
            card.addView(Ui.text(context, context.getString(R.string.zombie_section_empty)))
            return
        }
        zombies.forEachIndexed { index, candidate ->
            if (index > 0) Ui.divider(card)
            val entry = candidate.process
            val reasonText =
                when (candidate.reason) {
                    ZombieReason.DUPLICATE_ROOT_SERVICE ->
                        context.getString(R.string.zombie_reason_duplicate)
                    ZombieReason.ORPHAN_USER_SERVICE ->
                        context.getString(R.string.zombie_reason_orphan)
                    ZombieReason.DEFUNCT ->
                        context.getString(R.string.zombie_reason_defunct, entry.ppid)
                }
            addProcessRow(
                parent = card,
                entry = entry,
                detailLine = reasonText,
                killable = candidate.killable,
            )
        }
    }

    private fun renderHelperSection(helpers: List<HelperProcessInfo>) {
        Ui.section(listContainer, context.getString(R.string.zombie_section_helpers))
        val card = Ui.card(listContainer)
        if (helpers.isEmpty()) {
            card.addView(Ui.text(context, context.getString(R.string.zombie_helpers_empty)))
            return
        }
        helpers.forEachIndexed { index, helper ->
            if (index > 0) Ui.divider(card)
            val detail =
                context.getString(R.string.zombie_helper_owner_running, helper.ownerPackage)
            addProcessRow(
                parent = card,
                entry = helper.process,
                detailLine = detail,
                killable = helper.killable,
            )
        }
    }

    private fun addProcessRow(
        parent: LinearLayout,
        entry: ProcessEntry,
        detailLine: String,
        killable: Boolean,
    ) {
        val density = context.resources.displayMetrics.density
        parent.addView(Ui.text(context, entry.name, title = true))
        val uidLabel =
            when (entry.uid) {
                0 -> "root"
                2000 -> "shell"
                else -> "uid ${entry.uid}"
            }
        val meta =
            context.getString(
                R.string.zombie_process_meta,
                entry.pid,
                uidLabel,
                ZombieProcessDetector.formatMemoryKb(entry.rssKb),
                entry.elapsedText,
            )
        parent.addView(Ui.text(context, "$meta\n$detailLine"))
        if (killable) {
            parent.addView(
                MaterialButton(context, null, M.attr.materialButtonOutlinedStyle).apply {
                    setText(R.string.zombie_kill_one)
                    minHeight = (44 * density).toInt()
                    setOnClickListener { kill(listOf(entry)) }
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = (4 * density).toInt() },
            )
        }
    }

    fun destroy() {
        destroyed.set(true)
        executor.shutdownNow()
    }
}
