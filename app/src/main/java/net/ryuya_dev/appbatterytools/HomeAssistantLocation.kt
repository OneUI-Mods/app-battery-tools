package net.ryuya_dev.appbatterytools

/** ホストのリクエストを複製し、優先度など指定外の設定を引き継ぐ。 */
internal class HomeAssistantLocation(loader: ClassLoader, private val requestType: Class<*>) {
    private val builder by lazy { loader.loadClass("${requestType.name}\$Builder") }

    fun rebuild(original: Any, failed: (Throwable) -> Unit): Any =
        try {
            val copy = builder.getConstructor(requestType).newInstance(original)
            builder
                .getMethod("setIntervalMillis", Long::class.javaPrimitiveType)
                .invoke(copy, 300_000L)
            builder
                .getMethod("setMinUpdateIntervalMillis", Long::class.javaPrimitiveType)
                .invoke(copy, 60_000L)
            builder
                .getMethod("setMaxUpdateDelayMillis", Long::class.javaPrimitiveType)
                .invoke(copy, 900_000L)
            builder
                .getMethod("setMinUpdateDistanceMeters", Float::class.javaPrimitiveType)
                .invoke(copy, 50.0f)
            checkNotNull(requestType.cast(builder.getMethod("build").invoke(copy)))
        } catch (error: Exception) {
            failed(error)
            original
        } catch (error: LinkageError) {
            failed(error)
            original
        }
}
