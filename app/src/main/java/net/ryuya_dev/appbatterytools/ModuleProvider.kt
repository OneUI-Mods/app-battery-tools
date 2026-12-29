package net.ryuya_dev.appbatterytools

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** モジュールの内部領域で、対象別に解析世代と診断情報を管理する。 */
class ModuleProvider : ContentProvider() {
    private sealed interface Host

    private data class Identity(val generation: String, val apk: String, val files: List<String>) :
        Host

    private data class Protected(val mechanism: Protection) : Host

    private data class Inspection(
        val generation: String,
        val nativeLibraryDir: String?,
        val protection: Protection?,
    )

    // 頻繁な診断報告のたびに APK を開かないよう、対象ごとに最新の世代だけを保持する。
    private val inspections = ConcurrentHashMap<String, Inspection>()

    private val slots by lazy {
        val worker = BackgroundExecutors.serial("BatteryDiscovery", idleMillis = 1_000)
        Targets.all.associate { target ->
            val name = target.packageName
            name to
                DiscoverySlot(
                    worker,
                    { GenerationStore(File(appContext().filesDir, "dexkit/$name")) },
                    { notify(discoveryUri(name)) },
                )
        }
    }

    private fun appContext() = checkNotNull(context)

    private fun notify(uri: Uri) = appContext().contentResolver.notifyChange(uri, null, 0)

    // 起動理由が判明する前に全対象を探索しない。
    override fun onCreate() = true

    @Suppress("DEPRECATION")
    private fun identity(target: Targets.Target): Host? {
        return try {
            val info =
                appContext()
                    .packageManager
                    .getPackageInfo(
                        target.packageName,
                        PackageManager.GET_SIGNING_CERTIFICATES,
                    )
            val app = checkNotNull(info.applicationInfo)
            val platform =
                if (target.packageName == Targets.SEAD) listOf(CameraWorkerDiscovery.FRAMEWORK)
                else emptyList()
            val files = listOf(app.sourceDir) + app.splitSourceDirs.orEmpty() + platform
            val fileSignatures = files.map { path ->
                val file = File(path)
                "$path:${file.length()}:${file.lastModified()}"
            }
            val generation =
                GenerationStore.buildGenerationKey(
                    rule = target.rule,
                    moduleVersionCode = BuildConfig.VERSION_CODE,
                    fingerprint = android.os.Build.FINGERPRINT.orEmpty(),
                    hostVersionCode = info.longVersionCode,
                    lastUpdateTime = info.lastUpdateTime,
                    certificate = target.certificate,
                    fileSignatures = fileSignatures,
                )
            // 再署名で証明書が変わった場合にも、停止理由だけは画面に伝える。
            val inspection =
                inspections.compute(target.packageName) { _, previous ->
                    if (
                        previous?.generation == generation &&
                            previous.nativeLibraryDir == app.nativeLibraryDir
                    )
                        previous
                    else
                        Inspection(
                            generation,
                            app.nativeLibraryDir,
                            ProtectedAppDetector.detect(app),
                        )
                }
            inspection?.protection?.let {
                return Protected(it)
            }
            val signers =
                info.signingInfo
                    ?.let {
                        if (it.hasMultipleSigners()) it.apkContentsSigners
                        else it.signingCertificateHistory
                    }
                    .orEmpty()
            if (target.certificate.isNotEmpty()) {
                check(
                    signers.any {
                        GenerationStore.digestBytes(it.toByteArray()) == target.certificate
                    },
                )
            } else {
                // フレームワークだけを使う対象でも、インストール済みの署名と呼び出し元の照合は維持する。
                check(target.isFrameworkOnly && signers.isNotEmpty())
            }
            Identity(generation, app.sourceDir, files)
        } catch (_: PackageManager.NameNotFoundException) {
            inspections.remove(target.packageName)
            null
        } catch (_: IllegalStateException) {
            null
        }
    }

    private fun prepare(target: Targets.Target, host: Host?): GenerationStore.Result =
        slots.getValue(target.packageName).prepare(
            (host as? Identity)?.generation,
            constantContract = target.isFrameworkOnly,
            protection = (host as? Protected)?.mechanism,
        ) {
            check(host is Identity)
            DiscoveryBindings.checked(
                (if (target.packageName == Targets.DIGIPOLICE)
                    DigiPoliceDiscovery.explore(host.apk, host.files)
                else ExtraDiscovery.explore(target.packageName, host.apk)) + ("apk" to host.apk),
                Targets.optionKeys,
            )
        }

    private fun selected(name: String?) =
        if (name.isNullOrBlank()) Targets.all else listOf(checkNotNull(Targets.find(name)))

    @Synchronized
    private fun reset(name: String?): Bundle {
        val targets = selected(name)
        val c = appContext()
        val prefs = c.getSharedPreferences("settings", 0)
        val nextEpoch = maxOf(prefs.getLong(KEY_RESET_EPOCH, 0L) + 1L, System.currentTimeMillis())
        check(prefs.edit().putLong(KEY_RESET_EPOCH, nextEpoch).commit())
        for (target in targets) {
            val state = c.getSharedPreferences("status_${target.packageName}", 0)
            if (state.getString("state", "") == "guard_blocked") {
                state
                    .edit()
                    .putString("state", "waiting")
                    .putString("error", "")
                    .putLong("updated", System.currentTimeMillis())
                    .apply()
            }
            slots.getValue(target.packageName).reset {
                inspections.remove(target.packageName)
                prepare(target, identity(target))
            }
        }
        return Bundle().apply { putLong(KEY_RESET_EPOCH, nextEpoch) }
    }

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val uid = Binder.getCallingUid()
        if (method == "configure") {
            require(uid == 0 || uid == Process.myUid())
            val input = checkNotNull(extras)
            require(input.keySet().all { it in Targets.optionKeys && input.get(it) is Boolean })
            val edit = appContext().getSharedPreferences("settings", 0).edit()
            input.keySet().forEach { edit.putBoolean(it, input.getBoolean(it)) }
            check(edit.commit())
            notify(SETTINGS_URI)
            return Bundle.EMPTY
        }
        if (method == "notify_settings") {
            require(uid == 0 || uid == Process.myUid())
            require(arg != null && arg in Targets.optionKeys)
            notify(settingsUri(arg))
            return Bundle.EMPTY
        }
        if (method == "reset") {
            require(uid == 0 || uid == Process.myUid())
            return reset(arg)
        }
        val c = appContext()
        if (method == "updates") {
            require(uid == Process.myUid())
            val target = checkNotNull(arg?.let(Targets::find))
            return Bundle().apply { putBundle(target.packageName, status(target)) }
        }
        if (method == "statuses" || method == "prepare") {
            require(uid == Process.myUid())
            val batch = Bundle()
            for (target in selected(arg)) {
                val host = identity(target)
                if (
                    host is Identity && (method == "prepare" || extras?.getBoolean("grant") == true)
                ) {
                    runCatching { ConfigurationAccess.grant(c, target) }
                }
                prepare(target, host)
                if (method == "prepare") notify(discoveryUri(target.packageName))
                else batch.putBundle(target.packageName, status(target))
            }
            return batch
        }
        val target = checkNotNull(Targets.find(arg ?: Targets.DIGIPOLICE))
        val external = uid != Process.myUid() && uid != 0 && uid != 2000
        if (external) {
            check(c.packageManager.getPackagesForUid(uid).orEmpty().contains(target.packageName))
        }
        val host = identity(target)
        if (host is Protected) {
            require(method == "settings" || method == "status" || method == "report")
            prepare(target, host)
            // 保護対象へ設定や探索結果を渡さず、古いプロセスからの報告も採用しない。
            return protectedStatus(host.mechanism)
        }
        if (external) checkNotNull(host) { "Reviewed installed host required" }
        if (method == "report") {
            val statePrefs = c.getSharedPreferences("status_${target.packageName}", 0)
            check(uid == Process.myUid() || (uid != 0 && uid != 2000))
            val input = checkNotNull(extras)
            val state = input.getString("state")
            require(
                state in
                    setOf(
                        "active",
                        "suppressed",
                        "disabled",
                        "not_ready",
                        "unsupported",
                        "removal_requested",
                        "error",
                        "wifi_paused",
                        "bg_paused",
                        "ble_blocked",
                        "wifi_active",
                        "cleanup_partial",
                        "guard_blocked",
                    ),
            )
            val error = input.getString("error", "").orEmpty().take(200)
            val count = input.getInt("released", statePrefs.getInt("released", 0))
            if (
                statePrefs.getString("state", "") != state ||
                    statePrefs.getString("error", "") != error ||
                    statePrefs.getInt("released", 0) != count
            ) {
                statePrefs
                    .edit()
                    .putString("state", state)
                    .putString("error", error)
                    .putInt("released", count)
                    .putLong("updated", System.currentTimeMillis())
                    .apply()
                notify(diagnosticUri(target.packageName))
            }
            return Bundle.EMPTY
        }
        require(method == "settings" || method == "status")
        val prefs = c.getSharedPreferences("settings", 0)
        // リセット世代と解析結果の組み合わせが、リセット処理をまたがないようにする。
        val (epoch, data) =
            synchronized(this) {
                prefs.getLong(KEY_RESET_EPOCH, 0L) to prepare(target, host)
            }
        return Bundle().apply {
            putBoolean("enabled", prefs.getBoolean("enabled", true))
            putLong(KEY_RESET_EPOCH, epoch)
            target.options.forEach {
                putBoolean(it.key, prefs.getBoolean(it.key, it.defaultEnabled))
            }
            putString("discovery", data.discoveryState)
            putInt("searches", slots.getValue(target.packageName).searches.get())
            putBoolean("ready", data.state == "ready")
            if (data.state == "ready")
                data.bindings.forEach { (key, value) -> putString(key, value) }
            if (method == "status") addDiagnostics(target)
        }
    }

    private fun protectedStatus(protection: Protection) =
        Bundle().apply {
            putBoolean("enabled", false)
            putBoolean("ready", false)
            putString("discovery", protection.state)
            putString("hostState", protection.state)
        }

    private fun status(target: Targets.Target): Bundle {
        val data = slots.getValue(target.packageName).snapshot()
        Protection.fromState(data.state)?.let {
            return protectedStatus(it)
        }
        return Bundle().apply {
            putString("discovery", data.discoveryState)
            putBoolean("ready", data.state == "ready")
            putString("area_guard", data.bindings["area_guard"])
            addDiagnostics(target)
        }
    }

    private fun Bundle.addDiagnostics(target: Targets.Target) {
        val state = appContext().getSharedPreferences("status_${target.packageName}", 0)
        putString("hostState", state.getString("state", "waiting"))
        putString("error", state.getString("error", ""))
        putInt("released", state.getInt("released", 0))
        putLong("updated", state.getLong("updated", 0))
    }

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        selectionArgs: Array<String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? =
        throw UnsupportedOperationException()

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<String>?): Int =
        throw UnsupportedOperationException()

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<String>?,
    ): Int = throw UnsupportedOperationException()

    companion object {
        const val KEY_RESET_EPOCH = "reset_epoch"
        val URI: Uri = Uri.parse("content://${Targets.AUTHORITY}")
        val DISCOVERY_URI: Uri = URI.buildUpon().appendPath("discovery").build()
        val SETTINGS_URI: Uri = URI.buildUpon().appendPath("settings").build()
        val DIAGNOSTIC_URI: Uri = URI.buildUpon().appendPath("diagnostic").build()

        fun discoveryUri(name: String): Uri = Uri.withAppendedPath(DISCOVERY_URI, name)

        fun settingsUri(name: String): Uri = Uri.withAppendedPath(SETTINGS_URI, name)

        fun diagnosticUri(name: String): Uri = Uri.withAppendedPath(DIAGNOSTIC_URI, name)
    }
}
