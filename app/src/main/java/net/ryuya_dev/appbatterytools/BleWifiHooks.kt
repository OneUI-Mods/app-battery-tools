package net.ryuya_dev.appbatterytools

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import java.lang.reflect.Method

/** ホスト内のイベントだけで動作し、端末全体の BLE 設定や接続状態は変更しない。 */
internal class BleWifiHooks(
    private val module: BatteryHookSession,
    private val context: Context,
    private val report: (String, Throwable?, Int?) -> Unit,
    private val requireWifi: Boolean = true,
    private val requireForeground: Boolean = false,
    private val alwaysBlock: Boolean = false,
) {
    private class Key(val scanner: BluetoothLeScanner, val token: Any) {
        override fun hashCode() =
            if (token is PendingIntent) token.hashCode() else System.identityHashCode(token)

        override fun equals(other: Any?) =
            other is Key &&
                scanner === other.scanner &&
                if (token is PendingIntent) token == other.token else token === other.token
    }

    private class Request(
        val scanner: BluetoothLeScanner,
        val method: Method,
        val arguments: Array<Any?>,
        val stop: Method,
    ) {
        var platformToken: Any = checkNotNull(arguments[2])
    }

    private val lock = Any()
    private val registry = ScanRegistry<Key, Request>()
    private val rejected = mutableMapOf<Key, Any>()
    private val internal = ThreadLocal<Boolean>()
    private val main = Handler(Looper.getMainLooper())
    private val connectivity by lazy { context.getSystemService(ConnectivityManager::class.java) }
    private val bluetooth = context.getSystemService(BluetoothManager::class.java)
    private val power by lazy { context.getSystemService(PowerManager::class.java) }
    private val activities = StartedActivities(::requestRefresh)
    private var allowed = false
    private var reportedState: String? = null
    @Volatile private var disposed = false
    @Volatile private var operational = false
    private val wifiNetworks = mutableSetOf<Network>()
    private val transitions = BackgroundExecutors.serial("BatteryBleTransition", idleMillis = 1_000)
    private val networkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = networkChanged(network, true)

            override fun onLost(network: Network) = networkChanged(network, false)
        }

    private fun networkChanged(network: Network, available: Boolean) {
        if (disposed) return
        val changed =
            synchronized(lock) {
                if (available) wifiNetworks.add(network) else wifiNetworks.remove(network)
            }
        if (changed) requestRefresh()
    }

    private fun requestRefresh() {
        if (!operational || disposed) return
        BackgroundExecutors.execute(transitions, { if (!disposed) report("error", it, null) }) {
            if (!disposed) refresh()
        }
    }

    private val screenReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) = requestRefresh()
        }

    private val bluetoothReset =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (disposed || intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, -1)
                if (
                    state == BluetoothAdapter.STATE_OFF ||
                        state == BluetoothAdapter.STATE_TURNING_OFF
                )
                    synchronized(lock) {
                        registry.clear()
                        rejected.clear()
                    }
            }
        }

    @SuppressLint("MissingPermission") // ホストの権限確認後、初回だけ接続状態を取得する。
    private fun initialWifiNetworks() =
        connectivity.allNetworks.filterTo(mutableSetOf()) {
            val caps = connectivity.getNetworkCapabilities(it)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true &&
                !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
        }

    /** Wi-Fi 単独の制御では従来どおり権限とアダプターの状態を確認する。 */
    private fun canScan() =
        context.checkSelfPermission(Manifest.permission.BLUETOOTH_SCAN) ==
            PackageManager.PERMISSION_GRANTED &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED &&
            bluetooth.adapter?.isEnabled == true

    private inline fun <T> platform(block: () -> T): T {
        internal.set(true)
        try {
            return block()
        } finally {
            internal.remove()
        }
    }

    /** OS からの遅延通知を登録世代に結び付ける。アプリ側のメソッド探索や追加フックは不要。 */
    private inner class ScanForwarder(
        private val key: Key,
        private val owner: ScanRegistry.Entry<Request>,
        private val callback: ScanCallback,
    ) : ScanCallback() {
        private fun current() =
            synchronized(lock) {
                !disposed && registry.generation(key) === owner
            }

        override fun onScanResult(callbackType: Int, result: ScanResult) {
            if (current()) callback.onScanResult(callbackType, result)
        }

        override fun onBatchScanResults(results: MutableList<ScanResult>) {
            if (current()) callback.onBatchScanResults(results)
        }

        override fun onScanFailed(errorCode: Int) {
            if (synchronized(lock) { !disposed && registry.removeIfCurrent(key, owner) }) {
                callback.onScanFailed(errorCode)
            }
        }
    }

    /** 登録上限の失敗と重複通知も、停止・再登録後には送らない。 */
    private fun postFailure(key: Key, code: Int) {
        val callback = key.token as? ScanCallback ?: return
        val owner = registry.generation(key)
        val ticket = if (owner == null) rejected.getOrPut(key) { Any() } else null
        main.post {
            val current =
                synchronized(lock) {
                    if (owner != null) registry.generation(key) === owner
                    else rejected.remove(key, ticket)
                }
            if (current && !disposed) callback.onScanFailed(code)
        }
    }

    /** ロック内では世代と引数を確定し、時間のかかる OS 呼び出しはロックの外で行う。 */
    private fun startArguments(key: Key, owner: ScanRegistry.Entry<Request>): Array<Any?> {
        val request = owner.request
        request.platformToken =
            if (key.token is ScanCallback) ScanForwarder(key, owner, key.token) else key.token
        return request.arguments.copyOf().also { it[2] = request.platformToken }
    }

    private fun interactive() = alwaysBlock || !requireForeground || power.isInteractive

    private fun decision(interactive: Boolean) =
        BleScanGatePolicy.decide(
            requireWifi,
            requireForeground,
            alwaysBlock,
            wifiNetworks.isNotEmpty(),
            interactive,
            activities.count(),
        )

    private fun refresh() {
        val interactive = interactive()
        val changes: List<Pair<Key, Request>>
        val decision: BleScanGatePolicy.Decision
        val reportChanged: Boolean
        synchronized(lock) {
            if (disposed) return
            decision = decision(interactive)
            reportChanged = reportedState != decision.state
            reportedState = decision.state
            allowed = decision.allowed
            // 画面遷移直後に保留した登録も拾う。既に同じ状態の登録は世代を変えない。
            changes = registry.transition(allowed)
        }
        val resume = decision.allowed
        // 診断のプロバイダー接続を待たず、先に実際の探索を停止・再開する。
        var error: Exception? = null
        val applyChanges = changes.isNotEmpty() && (requireForeground || canScan())
        if (applyChanges)
            for ((key, request) in changes) {
                val owner: ScanRegistry.Entry<Request>
                val arguments: Array<Any?>
                synchronized(lock) {
                    if (disposed || !registry.isCurrent(key, request, resume)) continue
                    owner = checkNotNull(registry.generation(key))
                    arguments =
                        if (resume) startArguments(key, owner) else arrayOf(request.platformToken)
                }
                try {
                    val result = platform {
                        val method = if (resume) request.method else request.stop
                        method.invoke(request.scanner, *arguments)
                    }
                    if (resume) reconcileStart(key, owner, arguments[2], result)
                } catch (failure: Exception) {
                    synchronized(lock) { registry.removeIfCurrent(key, owner) }
                    error = failure
                }
            }
        if (disposed) return
        if (error != null) report("error", error, null)
        else if (reportChanged) report(decision.state, null, null)
    }

    private fun reconcileStart(
        key: Key,
        owner: ScanRegistry.Entry<Request>,
        token: Any?,
        result: Any?,
    ) {
        synchronized(lock) {
            if (result is Int && result != 0) {
                registry.removeIfCurrent(key, owner)
                return
            }
            val current = registry.generation(key)
            if (current === owner) return
            // PendingIntent は同じ実体を再利用するため、後続の登録を停止しない。
            if (token is PendingIntent && current?.active == true) return
        }
        // 再登録の応答前に停止が届いた場合、遅れて受理された古い登録だけを取り消す。
        platform { owner.request.stop.invoke(key.scanner, token) }
    }

    @SuppressLint("MissingPermission") // モジュール自体はこの権限を要求しない。
    fun install() {
        module.onRetire {
            disposed = true
            transitions.shutdownNow()
        }
        if (requireForeground && !alwaysBlock) {
            (context as? Application)?.let { activities.install(module, it) }
            val filter =
                IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_USER_PRESENT)
                }
            context.registerReceiver(screenReceiver, filter, Context.RECEIVER_EXPORTED)
            module.onRetire { context.unregisterReceiver(screenReceiver) }
        }
        if (requireWifi && !alwaysBlock) {
            check(
                context.checkSelfPermission(Manifest.permission.ACCESS_NETWORK_STATE) ==
                    PackageManager.PERMISSION_GRANTED,
            ) {
                "Host lacks network-state permission"
            }
            connectivity.registerNetworkCallback(
                NetworkRequest.Builder()
                    .clearCapabilities()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                    .build(),
                networkCallback,
                main,
            )
            module.onRetire { connectivity.unregisterNetworkCallback(networkCallback) }
            val initial = initialWifiNetworks()
            synchronized(lock) {
                wifiNetworks.addAll(initial)
            }
        }
        val initialDecision = decision(interactive())
        allowed = initialDecision.allowed
        reportedState = initialDecision.state
        // Bluetooth の停止時に登録を破棄し、次の探索再開時に古い要求が復活するのを防ぐ。
        context.registerReceiver(
            bluetoothReset,
            IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            Context.RECEIVER_EXPORTED,
        )
        module.onRetire { context.unregisterReceiver(bluetoothReset) }
        val scanner = BluetoothLeScanner::class.java
        for (tokenType in listOf(ScanCallback::class.java, PendingIntent::class.java)) {
            val start =
                scanner.getDeclaredMethod(
                    "startScan",
                    List::class.java,
                    ScanSettings::class.java,
                    tokenType,
                )
            val stop = scanner.getDeclaredMethod("stopScan", tokenType)
            module.hook(start).intercept { chain ->
                if (
                    !operational ||
                        internal.get() == true ||
                        (chain.args[1] !is ScanSettings &&
                            !(tokenType == PendingIntent::class.java && chain.args[1] == null)) ||
                        chain.args[2] == null ||
                        (!alwaysBlock && !requireForeground && !canScan())
                )
                    return@intercept chain.proceed()
                val key = Key(chain.thisObject as BluetoothLeScanner, checkNotNull(chain.args[2]))
                val owner: ScanRegistry.Entry<Request>
                val arguments: Array<Any?>
                // 停止処理がワーカーで実行される前に届いた新規登録も保留する。
                val interactive = interactive()
                synchronized(lock) {
                    if (registry.contains(key)) {
                        postFailure(key, ScanCallback.SCAN_FAILED_ALREADY_STARTED)
                        return@intercept if (key.token is PendingIntent) 0 else null
                    }
                    if (!registry.canAdd()) {
                        val code = ScanCallback.SCAN_FAILED_APPLICATION_REGISTRATION_FAILED
                        postFailure(key, code)
                        return@intercept if (key.token is PendingIntent) code else null
                    }
                    rejected.remove(key)
                    val args: Array<Any?> = chain.args.toTypedArray()
                    (args[0] as? List<*>)?.let { args[0] = ArrayList(it) }
                    val startNow = allowed && (!requireForeground || decision(interactive).allowed)
                    registry.add(key, Request(key.scanner, start, args, stop), startNow)
                    if (!startNow) {
                        if (allowed) requestRefresh()
                        return@intercept if (key.token is PendingIntent) 0 else null
                    }
                    owner = checkNotNull(registry.generation(key))
                    arguments = startArguments(key, owner)
                }
                try {
                    val result = chain.proceed(arguments)
                    reconcileStart(key, owner, arguments[2], result)
                    result
                } catch (failure: Throwable) {
                    synchronized(lock) { registry.removeIfCurrent(key, owner) }
                    throw failure
                }
            }
            module.hook(stop).intercept { chain ->
                if (!operational || internal.get() == true || chain.args[0] == null)
                    return@intercept chain.proceed()
                val key = Key(chain.thisObject as BluetoothLeScanner, checkNotNull(chain.args[0]))
                val token =
                    synchronized(lock) {
                        rejected.remove(key)
                        registry.remove(key)?.request?.platformToken
                    }
                if (token == null) chain.proceed() else chain.proceed(arrayOf(token))
            }
        }
        val flush = scanner.getDeclaredMethod("flushPendingScanResults", ScanCallback::class.java)
        module.hook(flush).intercept { chain ->
            val callback = chain.args[0] as? ScanCallback ?: return@intercept chain.proceed()
            val key = Key(chain.thisObject as BluetoothLeScanner, callback)
            val token = synchronized(lock) { registry.generation(key)?.request?.platformToken }
            if (token == null) chain.proceed() else chain.proceed(arrayOf(token))
        }
        module.beforeRetirement {
            synchronized(lock) {
                registry.size == 0 && transitions.activeCount == 0 && transitions.queue.isEmpty()
            }
        }
        module.onRetire {
            disposed = true
            operational = false
            synchronized(lock) { rejected.clear() }
            main.removeCallbacksAndMessages(null)
        }
        operational = true
        report(initialDecision.state, null, null)
    }
}
