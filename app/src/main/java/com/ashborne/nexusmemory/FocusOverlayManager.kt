package com.ashborne.nexusmemory

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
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

    private fun isSystemPackage(appInfo: ApplicationInfo?): Boolean {
        if (appInfo == null) return true
        val flags = appInfo.flags
        val isSys = (flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
            (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        if (!isSys) return false
        val pkg = appInfo.packageName.orEmpty()
        val allowedSystemPrefixes = listOf(
            "com.whatsapp",
            "com.android.chrome",
            "com.google.android.youtube",
            "com.google.android.gm",
            "org.telegram.messenger",
            "com.facebook.katana",
            "com.instagram.android",
            "com.snapchat.android",
            "com.twitter.android",
            "com.zhiliaoapp.musically"
        )
        return allowedSystemPrefixes.none { pkg.startsWith(it) }
    }

    fun loadCandidateApps(context: Context, forceRefresh: Boolean = false): List<Pair<String, String>> {
        if (!forceRefresh) {
            cachedCandidates?.let { return it }
        }
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val result = resolved
            .mapNotNull { ri ->
                val actInfo = ri.activityInfo ?: return@mapNotNull null
                val pkg = actInfo.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                if (isSystemPackage(actInfo.applicationInfo)) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty()
                if (label.isBlank() || label == pkg) return@mapNotNull null
                pkg to label
            }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
        cachedCandidates = result
        return result
    }

    fun showFromNotification(context: Context) {
        if (isOpening || overlayView != null) return
        if (!canDrawOverlays(context)) {
            requestOverlayPermission(context)
            return
        }
        isOpening = true
        val appCtx = context.applicationContext
        val initiallySelected = FocusController.pinnedPackages.value

        cachedCandidates?.let { cached ->
            mainHandler.post {
                isOpening = false
                showOverlayPicker(
                    context = appCtx,
                    candidates = cached,
                    initiallySelected = initiallySelected,
                    onConfirm = { chosen ->
                        FocusController.setPinnedPackages(chosen)
                        FocusController.setFocusActive(true)
                        val toStop = cached.map { it.first }.filter { it !in chosen }
                        FocusController.dispatchEvent(FocusController.ACTION_CLOSE_OTHERS)
                        FocusController.showOrUpdateNotification(
                            appCtx,
                            true,
                            chosen.size,
                            "Focus actif : \${toStop.size} autres apps ciblées"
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
                        FocusController.setPinnedPackages(chosen)
                        FocusController.setFocusActive(true)
                        val toStop = candidates.map { it.first }.filter { it !in chosen }
                        FocusController.dispatchEvent(FocusController.ACTION_CLOSE_OTHERS)
                        FocusController.showOrUpdateNotification(
                            appCtx,
                            true,
                            chosen.size,
                            "Focus actif : \${toStop.size} autres apps ciblées"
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

        for ((pkg, appLabel) in candidates) {
            val cb = CheckBox(context).apply {
                text = appLabel.ifBlank { pkg }
                textSize = 15f
                setTextColor(Color.parseColor("#1D1B20"))
                isChecked = pkg in selected
                setPadding(8, 12, 8, 12)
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
