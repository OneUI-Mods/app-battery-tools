package net.ryuya_dev.appbatterytools

/** 探索結果の文字列による設定や状態の上書きを防ぐ。 */
internal object DiscoveryBindings {
    private val reserved =
        setOf(
            ModuleProvider.KEY_RESET_EPOCH,
            "ready",
            "discovery",
            "searches",
            "hostState",
            "error",
            "released",
            "updated",
        )

    fun checked(bindings: Map<String, String?>, optionKeys: Set<String>): Map<String, String?> {
        require(bindings.keys.none { it in optionKeys || it in reserved }) {
            "Discovery binding collides with configuration"
        }
        return bindings
    }
}
