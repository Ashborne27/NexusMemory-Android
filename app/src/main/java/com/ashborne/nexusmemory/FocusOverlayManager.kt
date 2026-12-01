package com.ashborne.nexusmemory

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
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


    fun loadCandidateApps(context: Context): List<Pair<String, String>> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN, null).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        return resolved
            .mapNotNull { ri ->
                val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == context.packageName) return@mapNotNull null
                val label = ri.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
                pkg to label
            }
            .distinctBy { it.first }
            .sortedBy { it.second.lowercase() }
    }

    fun showFromNotification(context: Context) {
        if (!canDrawOverlays(context)) {
            requestOverlayPermission(context)
            return
        }
        val candidates = loadCandidateApps(context)
        val initiallySelected = FocusController.pinnedPackages.value
        showOverlayPicker(
            context = context,
            candidates = candidates,
            initiallySelected = initiallySelected,
            onConfirm = { chosen ->
                FocusController.setPinnedPackages(chosen)
                FocusController.setFocusActive(true)
                val toStop = candidates.map { it.first }.filter { it !in chosen }
                FocusController.dispatchEvent(FocusController.ACTION_CLOSE_OTHERS)
                FocusController.showOrUpdateNotification(
                    context,
                    true,
                    chosen.size,
                    "Focus actif : ${toStop.size} autres apps ciblées"
                )
            }
        )
    }

    fun dismiss() {
        val view = overlayView ?: return
        overlayView = null
        try {
            val wm = view.context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
            wm?.removeView(view)
        } catch (_: Throwable) {
        }
    }
}
