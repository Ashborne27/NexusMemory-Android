package com.ashborne.nexusmemory

import android.os.RemoteException
import android.util.Log
import java.io.BufferedReader
import java.io.InputStreamReader
import kotlin.system.exitProcess

class ForceStopUserService : IForceStopService.Stub() {

    private val protectedPackages = setOf(
        "com.ashborne.nexusmemory",
        "moe.shizuku.privileged.api",
        "com.termux"
    )

        private val protectedPrefixes = listOf(
        "com.android.inputmethod",
        "com.google.android.inputmethod",
        "com.samsung.android.honeyboard",
        "com.sec.android.app.launcher",
        "com.miui.home",
        "com.oneplus.launcher",
        "com.android.launcher",
        "com.android.providers."
    )

    private val extraProtectedPackages = setOf(
        "android",
        "com.android.systemui",
        "com.android.settings",
        "com.android.phone",
        "com.android.server.telecom",
        "com.android.incallui",
        "com.android.contacts",
        "com.android.packageinstaller",
        "com.google.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.google.android.permissioncontroller"
    )

    private fun isSafePackageName(pkg: String): Boolean {
        if (pkg.isEmpty()) return false
        if (protectedPackages.contains(pkg) || extraProtectedPackages.contains(pkg)) return false
        if (protectedPrefixes.any { pkg.startsWith(it) }) return false
        return true
    }

    override fun forceStopPackage(packageName: String?): Int {
        val pkg = packageName?.trim().orEmpty()
        if (!isSafePackageName(pkg)) {
            return -1
        }
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "am force-stop $pkg"))
            val stderr = BufferedReader(InputStreamReader(proc.errorStream)).use { it.readText() }
            val code = proc.waitFor()
            if (code == 0 && stderr.isBlank()) 0 else -2
        } catch (e: Exception) {
            Log.e("ForceStopUserService", "Erreur am force-stop $pkg", e)
            -3
        }
    }

    





    private fun getActiveProcessNames(): Set<String> {
        return try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "ps -A -o NAME"))
            val names = mutableSetOf<String>()
            proc.inputStream.bufferedReader().useLines { lines ->
                for (rawLine in lines) {
                    val name: String = rawLine.trim().substringBefore(":")
                    if (name.isNotEmpty() && name != "NAME") {
                        names.add(name)
                    }
                }
            }
            proc.waitFor()
            names
        } catch (_: Throwable) {
            emptySet()
        }
    }

    override fun forceStopPackages(packageNames: Array<out String>?): Int {
        val list: List<String> = packageNames
            ?.mapNotNull { raw: String ->
                val pkg: String = raw.trim()
                if (!isSafePackageName(pkg)) null else pkg
            }
            ?.distinct()
            ?: emptyList()
        if (list.isEmpty()) return 0
        val activeProcs: Set<String> = getActiveProcessNames()
        val targets: List<String> = if (activeProcs.isNotEmpty()) {
            list.filter { pkg: String ->
                val prefix = "$pkg:"
                activeProcs.any { procName: String -> procName == pkg || procName.startsWith(prefix) }
            }
        } else {
            list
        }
        if (targets.isEmpty()) return 0
        return try {
            var allOk = true
            val chunks: List<List<String>> = targets.chunked(5)
            chunks.forEachIndexed { index: Int, group: List<String> ->
                val joined: String = group.joinToString("; ") { pkg: String ->
                    val safe: String = pkg.replace("'", "'\\''")
                    "am force-stop '$safe'"
                }
                val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", joined))
                val code: Int = proc.waitFor()
                if (code != 0) allOk = false
                if (index < chunks.lastIndex) {
                    try {
                        Thread.sleep(60L)
                    } catch (_: InterruptedException) {
                    }
                }
            }
            if (allOk) targets.size else -2
        } catch (e: Exception) {
            Log.e("ForceStopUserService", "Erreur batch am force-stop", e)
            -3
        }
    }

    @Throws(RemoteException::class)
    override fun destroy() {
        exitProcess(0)
    }

    override fun getRunningRamSummary(): String {
        val map = mutableMapOf<String, Long>()
        try {
            val proc = Runtime.getRuntime().exec(arrayOf("sh", "-c", "ps -A -o RSS,NAME"))
            proc.inputStream.bufferedReader().useLines { lines ->
                for (rawLine in lines) {
                    val trimmed = rawLine.trim()
                    if (trimmed.isEmpty() || trimmed.startsWith("RSS")) continue
                    val parts = trimmed.split(" ")
                    val tokens = parts.filter { it.isNotEmpty() }
                    if (tokens.size >= 2) {
                        val rssKb = tokens[0].toLongOrNull() ?: 0L
                        val procName = tokens.last().substringBefore(":")
                        val mb = rssKb / 1024L
                        if (mb > 0L && procName.contains(".")) {
                            val prev = map[procName] ?: 0L
                            if (mb > prev) {
                                map[procName] = mb
                            }
                        }
                    }
                }
            }
            proc.waitFor()
        } catch (_: Throwable) {
        }
        return map.entries.joinToString(",") { "${it.key}=${it.value}" }
    }
}
