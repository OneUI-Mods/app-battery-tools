package net.ryuya_dev.appbatterytools

import io.github.libxposed.api.XposedInterface.ExceptionMode
import java.io.IOException
import java.lang.reflect.Modifier

/** コマンド名を照合し、ログの文字列やファイル名が引数に含まれるだけなら通す。 */
internal object LogcatCommandPolicy {
    private val whitespace = Regex("\\s+")
    private val assignment = Regex("[A-Za-z_][A-Za-z0-9_]*=.*")

    fun blocks(command: String): Boolean {
        val parts = command.trim().split(whitespace, limit = 3)
        if (parts.size == 3 && parts[1] == "-c") {
            return blocks(
                listOf(parts[0], parts[1], parts[2].removeSurrounding("\"").removeSurrounding("'")),
            )
        }
        return blocks(parts)
    }

    fun blocks(command: List<String>): Boolean {
        val executable = command.firstOrNull() ?: return false
        if (executable.substringAfterLast('/') == "logcat") return true
        if ((executable != "sh" && executable != "/system/bin/sh") || command.getOrNull(1) != "-c")
            return false
        return shellStartsLogcat(command.getOrNull(2) ?: return false)
    }

    /** 引用・エスケープを考慮し、パイプや条件実行の各コマンドの先頭だけを調べる。 */
    private fun shellStartsLogcat(script: String): Boolean {
        var quote: Char? = null
        var escaped = false
        var head = true
        val word = StringBuilder()
        fun finishWord(): Boolean {
            if (word.isEmpty()) return false
            val token = word.toString()
            word.setLength(0)
            if (
                !head ||
                    token == "exec" ||
                    token == "command" ||
                    token == "!" ||
                    assignment.matches(token)
            )
                return false
            head = false
            return token.substringAfterLast('/') == "logcat"
        }
        var comment = false
        for (c in script) {
            when {
                comment && c != '\n' -> continue
                escaped -> {
                    word.append(c)
                    escaped = false
                }
                c == '\\' && quote != '\'' -> escaped = true
                quote != null -> if (c == quote) quote = null else word.append(c)
                c == '\'' || c == '"' -> quote = c
                c == '#' && word.isEmpty() -> comment = true
                c in ";&|\n()" -> {
                    if (finishWord()) return true
                    head = true
                    comment = false
                }
                c.isWhitespace() -> if (finishWord()) return true
                else -> word.append(c)
            }
        }
        return quote == null && finishWord()
    }
}

internal class LogcatProcessGuardHooks(
    private val module: BatteryHookSession,
    private val changed: () -> Unit,
) {
    fun install() {
        val start = ProcessBuilder::class.java.getMethod("start")
        val methods =
            Runtime::class.java.declaredMethods.filter {
                it.name == "exec" &&
                    Modifier.isPublic(it.modifiers) &&
                    it.returnType == Process::class.java
            }
        for (method in methods + start) {
            // 保護モードでは意図的な例外まで回復されるため、この入口だけ呼び出し元へ透過する。
            module.hook(method, ExceptionMode.PASSTHROUGH).interceptUntilRetirement { chain ->
                val block = runCatching {
                    if (method == start)
                        LogcatCommandPolicy.blocks((chain.thisObject as ProcessBuilder).command())
                    else
                        when (val command = chain.args.firstOrNull()) {
                            is String -> LogcatCommandPolicy.blocks(command)
                            is Array<*> -> LogcatCommandPolicy.blocks(command.map { it as String })
                            else -> false
                        }
                }
                    .getOrDefault(false)
                if (block) {
                    val error = IOException("Blocked background logcat by AppBatteryTools")
                    runCatching { changed() }.exceptionOrNull()?.let(error::addSuppressed)
                    throw error
                }
                chain.proceed()
            }
        }
    }
}
