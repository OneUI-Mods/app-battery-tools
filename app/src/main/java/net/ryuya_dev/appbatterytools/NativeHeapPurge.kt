package net.ryuya_dev.appbatterytools

import android.content.pm.ApplicationInfo
import android.os.Build
import android.os.Process
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * Bionic Scudo の mallopt(M_PURGE_ALL, 0) を呼び出し、プロセス内の解放済みネイティブヒープ
 * （空きプール）をOSへ即時返却するヘルパ。機能・状態には一切影響しない。
 */
internal object NativeHeapPurge {
    @Volatile private var moduleInfo: ApplicationInfo? = null

    fun configure(info: ApplicationInfo) {
        moduleInfo = info
    }

    private val available: Boolean by lazy {
        try {
            loadModuleLibrary("abt_heap_purge")
            true
        } catch (error: LinkageError) {
            Log.w("AppBatteryTools", "NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        } catch (error: IOException) {
            Log.w("AppBatteryTools", "NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        } catch (error: SecurityException) {
            Log.w("AppBatteryTools", "NATIVE_HEAP_PURGE_UNAVAILABLE ${error.javaClass.simpleName}")
            false
        }
    }

    /** 未使用Scudoネイティブヒープの返却を試行し、成功時のみ true を返す。 */
    fun purge(): Boolean {
        if (!available) return false
        return try {
            nativePurge()
        } catch (error: LinkageError) {
            Log.w("AppBatteryTools", "NATIVE_HEAP_PURGE_FAILED ${error.javaClass.simpleName}")
            false
        }
    }

    private fun loadModuleLibrary(name: String) {
        val info = moduleInfo
        if (info == null) {
            System.loadLibrary(name)
            return
        }
        val fileName = "lib$name.so"
        val extracted = File(info.nativeLibraryDir, fileName)
        if (extracted.isFile) {
            System.load(extracted.absolutePath)
            return
        }
        val abis =
            if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS
        val entry =
            ZipFile(info.sourceDir).use { zip ->
                abis
                    .asSequence()
                    .map { "lib/$it/$fileName" }
                    .firstOrNull { zip.getEntry(it)?.method == ZipEntry.STORED }
            } ?: throw UnsatisfiedLinkError("No compatible stored library $name")
        System.load("${info.sourceDir}!/$entry")
    }

    @JvmStatic private external fun nativePurge(): Boolean
}
