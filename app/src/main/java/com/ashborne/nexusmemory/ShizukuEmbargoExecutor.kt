package com.ashborne.nexusmemory

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import java.util.concurrent.Executors
import android.os.IBinder
import android.os.Looper
import rikka.shizuku.Shizuku

object ShizukuEmbargoExecutor {
    private const val PREFS_NAME = "nexus_focus_embargo_prefs"
    private const val KEY_PINNED = "pinned_packages"
    private const val KEY_ACTIVE = "embargo_active"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val embargoExecutor = Executors.newSingleThreadExecutor()
    @Volatile
    private var boundService: IForceStopService? = null
    @Volatile
    private var isBinding: Boolean = false
    @Volatile
    private var isRunningBatch: Boolean = false
    private var pendingTargets: List<String> = emptyList()
    private var allKnownPackages: List<String> = emptyList()

    private val protectedPackages = setOf(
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
        "com.google.android.permissioncontroller",
        "com.android.vending",
        "com.ashborne.nexusmemory",
        "moe.shizuku.privileged.api",
        "com.termux",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.android.networkstack",
        "com.android.networkstack.tethering.inprocess",
        "com.android.captiveportallogin",
        "com.sec.unifiedwfc",
        "com.samsung.android.lool",
        "com.samsung.android.sm.devicesecurity",
        "com.termux.boot"
    )

    private val protectedPrefixes = listOf(
        "com.android.inputmethod",
        "com.google.android.inputmethod",
        "com.samsung.android.honeyboard",
        "com.sec.android.app.launcher",
        "com.miui.home",
        "com.oneplus.launcher",
        "com.android.launcher",
        "com.android.providers.",
        "com.samsung.android.wifi.",
        "com.android.wifi.",
        "com.sec.ims",
        "com.samsung.android.mcfserver",
        "com.samsung.android.allshare."
    )

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBinding = false
            boundService = IForceStopService.Stub.asInterface(service)
            val targets = pendingTargets
            pendingTargets = emptyList()
            if (targets.isNotEmpty()) {
                runBatchForceStopAsync(targets)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBinding = false
            boundService = null
        }
    }

    fun savePinned(context: Context, pinned: Set<String>) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getStringSet(KEY_PINNED, emptySet()) ?: emptySet()
        val finalSet = if (pinned.isEmpty() && existing.isNotEmpty() && FocusController.focusActive.value) {
            existing
        } else {
            pinned.toSet()
        }
        prefs.edit().putStringSet(KEY_PINNED, finalSet).apply()
        FocusController.setPinnedPackages(finalSet)
    }

    fun loadSavedPinned(context: Context): Set<String> {
        val saved = context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getStringSet(KEY_PINNED, emptySet())
            ?: emptySet()
        val current = FocusController.pinnedPackages.value
        val merged = if (saved.isNotEmpty()) saved else current
        if (merged.isNotEmpty() && current != merged) {
            FocusController.setPinnedPackages(merged)
        }
        return merged
    }

    fun isPersistedActive(context: Context): Boolean {
        return try {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ACTIVE, false)
        } catch (_: Throwable) {
            false
        }
    }

    private fun setPersistedActive(context: Context, active: Boolean) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_ACTIVE, active)
            .apply()
    }

    private fun isSafeToStop(pkg: String, pinned: Set<String>): Boolean {
        if (pkg.isBlank() || pkg in pinned || pkg in protectedPackages) return false
        if (protectedPrefixes.any { pkg.startsWith(it) }) return false
        return true
    }

    fun computeTargets(context: Context, candidatePackages: List<String>, pinned: Set<String>): List<String> {
        val effectivePinned = pinned + FocusController.pinnedPackages.value + loadSavedPinned(context)
        val baseList = if (candidatePackages.isNotEmpty()) {
            candidatePackages
        } else {
            FocusOverlayManager.loadCandidateApps(context, forceRefresh = false).map { it.first }
        }
        return baseList
            .distinct()
            .filter { isSafeToStop(it, effectivePinned) }
    }

    fun startEmbargo(context: Context, candidatePackages: List<String>, pinned: Set<String>) {
        val appCtx = context.applicationContext
        savePinned(appCtx, pinned)
        setPersistedActive(appCtx, true)
        if (candidatePackages.isNotEmpty()) {
            allKnownPackages = candidatePackages.distinct()
        }
        FocusController.setPinnedPackages(pinned)
        FocusController.showOrUpdateNotification(appCtx, true, pinned.size)
        FocusController.setFocusActive(true)
        FocusEmbargoService.startService(appCtx)

        Thread {
            val targets = computeTargets(appCtx, allKnownPackages, pinned)
            mainHandler.post {
                executeOrBindAndStop(appCtx, targets)
            }
        }.start()
    }

    
    fun ensureBoundAndTick(context: Context) {
        val appCtx = context.applicationContext
        val persisted = isPersistedActive(appCtx)
        if (!FocusController.focusActive.value && !persisted) return
        if (persisted && !FocusController.focusActive.value) {
            FocusController.setFocusActive(true)
        }
        val pinned = loadSavedPinned(appCtx)
        if (FocusController.pinnedPackages.value != pinned) {
            FocusController.setPinnedPackages(pinned)
        }
        Thread {
            val targets = computeTargets(appCtx, allKnownPackages, pinned)
            if (targets.isNotEmpty()) {
                embargoExecutor.execute {
                    executeOrBindAndStop(appCtx, targets)
                }
            }
        }.start()
    }

    fun tickFromService(context: Context) {
        val appCtx = context.applicationContext
        val persisted = isPersistedActive(appCtx)
        if (!FocusController.focusActive.value && !persisted) return
        if (persisted && !FocusController.focusActive.value) {
            FocusController.setFocusActive(true)
        }
        val pinned = loadSavedPinned(appCtx)
        if (pinned.isNotEmpty() && FocusController.pinnedPackages.value != pinned) {
            FocusController.setPinnedPackages(pinned)
        }
        Thread {
            val targets = computeTargets(appCtx, allKnownPackages, pinned)
            if (targets.isNotEmpty()) {
                embargoExecutor.execute {
                    executeOrBindAndStop(appCtx, targets)
                }
            }
        }.start()
    }

    fun stopEmbargo(context: Context? = null) {
        context?.let {
            setPersistedActive(it, false)
            FocusEmbargoService.stopService(it)
        }
        FocusController.setFocusActive(false)
        pendingTargets = emptyList()
    }

    private fun executeOrBindAndStop(appCtx: Context, targets: List<String>) {
        if (targets.isEmpty()) return
        val svc = boundService
        if (svc != null) {
            runBatchForceStopAsync(targets)
            return
        }

        val shizukuReady = try {
            Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        } catch (_: Throwable) {
            false
        }

        if (!shizukuReady) return

        pendingTargets = targets
        if (!isBinding) {
            isBinding = true
            try {
                val args = Shizuku.UserServiceArgs(
                    ComponentName(appCtx.packageName, ForceStopUserService::class.java.name)
                )
                    .daemon(true)
                    .processNameSuffix("force_stop_service")
                    .debuggable(BuildConfig.DEBUG)
                    .version(1)
                Shizuku.bindUserService(args, serviceConnection)
            } catch (_: Throwable) {
                isBinding = false
            }
        }
    }

    private fun runBatchForceStopAsync(targets: List<String>) {
        if (isRunningBatch) return
        val svc = boundService ?: return
        isRunningBatch = true
        embargoExecutor.execute {
            try {
                if (FocusController.focusActive.value) {
                    svc.forceStopPackages(targets.toTypedArray())
                }
            } catch (_: Throwable) {
                boundService = null
            } finally {
                isRunningBatch = false
            }
        }
    }
}
