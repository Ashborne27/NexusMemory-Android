package com.ashborne.nexusmemory

import android.content.ComponentName
import android.content.Context
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import rikka.shizuku.Shizuku

object ShizukuEmbargoExecutor {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var boundService: IForceStopService? = null
    private var isBinding: Boolean = false
    private var pendingTargets: List<String> = emptyList()
    private var allKnownPackages: List<String> = emptyList()
    private var loopRunnable: Runnable? = null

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

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            isBinding = false
            boundService = IForceStopService.Stub.asInterface(service)
            val targets = pendingTargets
            pendingTargets = emptyList()
            if (targets.isNotEmpty()) {
                runForceStopAsync(targets)
            }
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            isBinding = false
            boundService = null
        }
    }

    private fun isSafeToStop(pkg: String, pinned: Set<String>): Boolean {
        if (pkg.isBlank() || pkg in pinned || pkg in protectedPackages) return false
        if (protectedPrefixes.any { pkg.startsWith(it) }) return false
        return true
    }

    fun computeTargets(context: Context, candidatePackages: List<String>, pinned: Set<String>): List<String> {
        val baseList = if (candidatePackages.isNotEmpty()) {
            candidatePackages
        } else {
            FocusOverlayManager.loadCandidateApps(context, forceRefresh = false).map { it.first }
        }
        return baseList
            .distinct()
            .filter { isSafeToStop(it, pinned) }
    }

    fun startEmbargo(context: Context, candidatePackages: List<String>, pinned: Set<String>) {
        val appCtx = context.applicationContext
        allKnownPackages = if (candidatePackages.isNotEmpty()) candidatePackages.distinct() else allKnownPackages
        val targets = computeTargets(appCtx, allKnownPackages, pinned)
        pendingTargets = targets
        FocusController.setPinnedPackages(pinned)
        FocusController.setFocusActive(true)
        FocusController.dispatchEvent(FocusController.ACTION_CLOSE_OTHERS)

        executeOrBindAndStop(appCtx, targets)
        scheduleMaintenanceLoop(appCtx)
    }

    fun stopEmbargo() {
        FocusController.setFocusActive(false)
        pendingTargets = emptyList()
        loopRunnable?.let { mainHandler.removeCallbacks(it) }
        loopRunnable = null
    }

    private fun scheduleMaintenanceLoop(appCtx: Context) {
        loopRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = object : Runnable {
            override fun run() {
                if (!FocusController.focusActive.value) return
                val pinned = FocusController.pinnedPackages.value
                val targets = computeTargets(appCtx, allKnownPackages, pinned)
                if (targets.isNotEmpty()) {
                    executeOrBindAndStop(appCtx, targets)
                }
                mainHandler.postDelayed(this, 12_000L)
            }
        }
        loopRunnable = runnable
        mainHandler.postDelayed(runnable, 12_000L)
    }

    private fun executeOrBindAndStop(appCtx: Context, targets: List<String>) {
        if (targets.isEmpty()) return
        val svc = boundService
        if (svc != null) {
            runForceStopAsync(targets)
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
                    .daemon(false)
                    .processNameSuffix("force_stop_service")
                    .debuggable(BuildConfig.DEBUG)
                    .version(1)
                Shizuku.bindUserService(args, serviceConnection)
            } catch (_: Throwable) {
                isBinding = false
            }
        }
    }

    private fun runForceStopAsync(targets: List<String>) {
        val svc = boundService ?: return
        Thread {
            for (pkg in targets) {
                if (!FocusController.focusActive.value) break
                try {
                    svc.forceStopPackage(pkg)
                } catch (_: Throwable) {
                }
            }
        }.start()
    }
}
