package com.ashborne.nexusmemory

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

object FocusOverlayManager {
    private var overlayView: View? = null
    private var isOpening: Boolean = false
    @Volatile
    private var cachedCandidates: List<Pair<String, String>>? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun canDrawOverlays(context: Context): Boolean {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(context)
    }

    fun requestOverlayPermission(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !Settings.canDrawOverlays(context)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    private fun getHomePackages(pm: PackageManager): Set<String> {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolveList: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(homeIntent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        }
        return resolveList.mapNotNull { it.activityInfo?.packageName }.toSet()
    }

    private fun isCriticalSystemPackage(pkg: String, homePackages: Set<String>, selfPkg: String): Boolean {
        if (pkg == selfPkg || pkg in homePackages) return true
        val criticalExact = setOf(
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
            "moe.shizuku.privileged.api",
            "rikka.shizuku"
        )
        if (pkg in criticalExact) return true
        val criticalPrefixes = listOf(
            "com.android.inputmethod",
            "com.google.android.inputmethod",
            "com.samsung.android.honeyboard",
            "com.sec.android.app.launcher",
            "com.miui.home",
            "com.oneplus.launcher",
            "com.android.launcher",
            "com.android.providers."
        )
        return criticalPrefixes.any { pkg.startsWith(it) }
    }

    fun preloadApps(context: Context) {
        val appCtx = context.applicationContext
        Thread {
            loadCandidateApps(appCtx, forceRefresh = false)
        }.start()
    }

    fun loadCandidateApps(context: Context, forceRefresh: Boolean = false): List<Pair<String, String>> {
        if (!forceRefresh) {
            cachedCandidates?.let { return it }
        }
        val pm = context.packageManager
        val homePackages = getHomePackages(pm)
        val launcherIntent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved: List<ResolveInfo> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(launcherIntent, PackageManager.ResolveInfoFlags.of(0L))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(launcherIntent, 0)
        }

        val list = resolved
            .mapNotNull { ri ->
                val actInfo = ri.activityInfo ?: return@mapNotNull null
                val pkg = actInfo.packageName ?: return@mapNotNull null
                if (isCriticalSystemPackage(pkg, homePackages, context.packageName)) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                pkg to label
            }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }

        cachedCandidates = list
        return list
    }

    fun showFromNotification(context: Context) {
        if (!canDrawOverlays(context)) {
            requestOverlayPermission(context)
            return
        }
        if (isOpening || overlayView != null) return
        isOpening = true

        val appCtx = context.applicationContext
        val initiallySelected = try {
            val fromController = FocusController.pinnedPackages.value
            if (fromController.isNotEmpty()) {
                ShizukuEmbargoExecutor.savePinned(appCtx, fromController)
                fromController
            } else {
                ShizukuEmbargoExecutor.loadSavedPinned(appCtx)
            }
        } catch (_: Throwable) {
            emptySet()
        }

        cachedCandidates?.let { cached ->
            mainHandler.post {
                isOpening = false
                showOverlayPicker(
                    context = appCtx,
                    candidates = cached,
                    initiallySelected = initiallySelected,
                    onConfirm = { chosen ->
                        val allPkgs = cached.map { it.first }
                        val toStop = ShizukuEmbargoExecutor.computeTargets(appCtx, allPkgs, chosen)
                        FocusController.setPinnedPackages(chosen)
                        ShizukuEmbargoExecutor.savePinned(appCtx, chosen)
                        ShizukuEmbargoExecutor.startEmbargo(appCtx, allPkgs, chosen)
                        FocusController.showOrUpdateNotification(
                            appCtx,
                            true,
                            chosen.size,
                            "Embargo actif : \${chosen.size} exclues • \${toStop.size} autres apps fermées"
                        )
                    }
                )
            }
            return
        }

        Thread {
            val candidates = loadCandidateApps(appCtx, forceRefresh = false)
            mainHandler.post {
                isOpening = false
                showOverlayPicker(
                    context = appCtx,
                    candidates = candidates,
                    initiallySelected = initiallySelected,
                    onConfirm = { chosen ->
                        val allPkgs = candidates.map { it.first }
                        val toStop = ShizukuEmbargoExecutor.computeTargets(appCtx, allPkgs, chosen)
                        FocusController.setPinnedPackages(chosen)
                        ShizukuEmbargoExecutor.savePinned(appCtx, chosen)
                        ShizukuEmbargoExecutor.startEmbargo(appCtx, allPkgs, chosen)
                        FocusController.showOrUpdateNotification(
                            appCtx,
                            true,
                            chosen.size,
                            "Embargo actif : \${chosen.size} exclues • \${toStop.size} autres apps fermées"
                        )
                    }
                )
            }
        }.start()
    }

    fun showOverlayPicker(
        context: Context,
        candidates: List<Pair<String, String>>,
        initiallySelected: Set<String>,
        onConfirm: (Set<String>) -> Unit
    ) {
        if (!canDrawOverlays(context)) {
            requestOverlayPermission(context)
            return
        }
        dismiss()

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        val selected = initiallySelected.toMutableSet()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            val bg = GradientDrawable().apply {
                setColor(Color.parseColor("#F5F2FA"))
                cornerRadius = 48f
            }
            background = bg
            setPadding(44, 44, 44, 36)
        }

        val title = TextView(context).apply {
            text = "Apps à garder ouvertes"
            textSize = 20f
            setTextColor(Color.parseColor("#1D1B20"))
            setPadding(0, 0, 0, 24)
        }
        root.addView(title)

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        val listContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val safeCandidates = candidates.take(180)
        for ((pkg, appLabel) in safeCandidates) {
            val cb = CheckBox(context).apply {
                text = appLabel.ifBlank { pkg }
                textSize = 15f
                setTextColor(Color.parseColor("#1D1B20"))
                isChecked = pkg in selected
                setPadding(8, 10, 8, 10)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(pkg) else selected.remove(pkg)
                }
            }
            listContainer.addView(cb)
        }

        scroll.addView(listContainer)
        root.addView(scroll)

        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, 24, 0, 0)
        }

        val btnCancel = Button(context).apply {
            text = "Annuler"
            setAllCaps(false)
            setTextColor(Color.parseColor("#6750A4"))
            setBackgroundColor(Color.TRANSPARENT)
            setOnClickListener { dismiss() }
        }

        val btnConfirm = Button(context).apply {
            text = "Fermer les autres"
            setAllCaps(false)
            setTextColor(Color.WHITE)
            val btnBg = GradientDrawable().apply {
                setColor(Color.parseColor("#6750A4"))
                cornerRadius = 60f
            }
            background = btnBg
            setPadding(36, 18, 36, 18)
            setOnClickListener {
                val chosen = selected.toSet()
                dismiss()
                onConfirm(chosen)
            }
        }

        actionsRow.addView(btnCancel)
        actionsRow.addView(btnConfirm)
        root.addView(actionsRow)

        val typeFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val maxHeight = (context.resources.displayMetrics.heightPixels * 0.65).toInt()
        val params = WindowManager.LayoutParams(
            (context.resources.displayMetrics.widthPixels * 0.90).toInt(),
            maxHeight,
            typeFlag,
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.CENTER
        }

        try {
            wm.addView(root, params)
            overlayView = root
        } catch (_: Throwable) {
            overlayView = null
        }
    }

    fun dismiss() {
        isOpening = false
        val view = overlayView ?: return
        overlayView = null
        try {
            val wm = view.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.removeView(view)
        } catch (_: Throwable) {
        }
    }
}
