package net.ryuya_dev.appbatterytools.startup

import dev.ryuya.xposedkit.CancelHandle
import dev.ryuya.xposedkit.UnlockGate

/** 登録中にロックが解除された場合も含めて、初期化を一度だけ実行する。 */
internal class UnlockStartup(
    private val isUnlocked: () -> Boolean,
    private val subscribe: (() -> Unit) -> (() -> Unit),
) {
    fun run(ready: () -> Unit) {
        UnlockGate.run(
            isUnlocked = isUnlocked,
            subscribe = { check -> CancelHandle(subscribe(check)) },
            onUnlocked = ready,
        )
    }
}
