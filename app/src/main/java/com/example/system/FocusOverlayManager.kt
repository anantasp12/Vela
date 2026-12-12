package com.example.system

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.example.R

object FocusOverlayManager {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var overlayView: View? = null
    private var timerTextView: TextView? = null
    private var blockedAppTextView: TextView? = null
    private var tickerRunnable: Runnable? = null

    private var showingTestPreview: Boolean = false

    fun isShowing(): Boolean = overlayView != null

    fun isTestPreview(): Boolean = showingTestPreview

    fun formatCleanCountdown(totalSeconds: Long): String {
        val safe = totalSeconds.coerceAtLeast(0L)
        val hours = safe / 3600L
        val minutes = (safe % 3600L) / 60L
        val seconds = safe % 60L
        return if (hours > 0L) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    fun showBlockingOverlay(
        context: Context,
        blockedAppName: String,
        isTestPreview: Boolean = false
    ) {
        val appContext = context.applicationContext
        if (!Settings.canDrawOverlays(appContext)) return

        mainHandler.post {
            if (overlayView != null) {
                if (isTestPreview == showingTestPreview && !isTestPreview) {
                    blockedAppTextView?.text = "$blockedAppName is paused"
                    updateOverlayTimer(appContext)
                    return@post
                }
                dismissOverlayImmediate(appContext)
            }

            val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
            val focusState = LocalFocusStore.refreshState(appContext)
            if (!isTestPreview && !focusState.active) return@post

            val density = appContext.resources.displayMetrics.density
            fun dp(value: Int): Int = (value * density).toInt()

            val displayFont = runCatching { ResourcesCompat.getFont(appContext, R.font.space_grotesk) }.getOrNull()
                ?: Typeface.DEFAULT_BOLD
            val bodyFont = runCatching { ResourcesCompat.getFont(appContext, R.font.plus_jakarta_sans) }.getOrNull()
                ?: Typeface.DEFAULT
            val monoFont = runCatching { ResourcesCompat.getFont(appContext, R.font.jetbrains_mono) }.getOrNull()
                ?: Typeface.MONOSPACE

            val root = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setBackgroundColor(Color.parseColor("#F2090D16"))
                setPadding(dp(28), dp(48), dp(28), dp(40))
            }

            // Minimal centered dark card
            val cardBg = GradientDrawable().apply {
                cornerRadius = dp(28).toFloat()
                setColor(Color.parseColor("#111827"))
                setStroke(dp(1), Color.parseColor("#1F2937"))
            }
            val card = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = cardBg
                setPadding(dp(26), dp(30), dp(26), dp(26))
            }

            // 1. Quiet status pill
            val accentColor = when {
                isTestPreview -> Color.parseColor("#34D399")
                focusState.strictEnforced -> Color.parseColor("#FB7185")
                else -> Color.parseColor("#38BDF8")
            }
            val pillBg = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(Color.parseColor("#1A2336"))
                setStroke(dp(1), Color.parseColor("#2A364F"))
            }
            val pillRow = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = pillBg
                setPadding(dp(12), dp(6), dp(14), dp(6))
            }
            val dotBg = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accentColor)
            }
            val dotView = View(appContext).apply {
                background = dotBg
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                    marginEnd = dp(8)
                }
            }
            val statusText = TextView(appContext).apply {
                text = when {
                    isTestPreview -> "Shield Preview"
                    focusState.strictEnforced -> "Strict Mode"
                    else -> "Focus Mode"
                }
                setTextColor(Color.parseColor("#E2E8F0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.create(bodyFont, Typeface.BOLD)
            }
            pillRow.addView(dotView)
            pillRow.addView(statusText)

            // 2. Short, clear title
            val titleView = TextView(appContext).apply {
                text = if (isTestPreview) "Shield Ready" else "$blockedAppName is paused"
                setTextColor(Color.parseColor("#F8FAFC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 21f)
                typeface = Typeface.create(displayFont, Typeface.BOLD)
                gravity = Gravity.CENTER
                setPadding(0, dp(22), 0, dp(18))
            }
            blockedAppTextView = titleView

            // 3. Clean tabular countdown + single-word caption
            val timerView = TextView(appContext).apply {
                text = if (isTestPreview && !focusState.active) {
                    "25:00"
                } else {
                    formatCleanCountdown(focusState.remainingSeconds)
                }
                setTextColor(Color.parseColor("#F8FAFC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 48f)
                typeface = Typeface.create(monoFont, Typeface.BOLD)
                fontFeatureSettings = "tnum"
                letterSpacing = 0.03f
                gravity = Gravity.CENTER
            }
            timerTextView = timerView

            val remainingCaption = TextView(appContext).apply {
                text = "remaining"
                setTextColor(Color.parseColor("#94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = bodyFont
                gravity = Gravity.CENTER
                setPadding(0, dp(2), 0, dp(28))
            }

            // 4. Single clean primary button ("Go Back" / "Done")
            val primaryBtnBg = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(Color.parseColor("#F8FAFC"))
            }
            val goBackBtn = TextView(appContext).apply {
                text = if (isTestPreview) "Done" else "Go Back"
                setTextColor(Color.parseColor("#090D16"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.create(bodyFont, Typeface.BOLD)
                gravity = Gravity.CENTER
                background = primaryBtnBg
                minimumHeight = dp(52)
                setPadding(dp(20), dp(14), dp(20), dp(14))
                setOnClickListener {
                    dismissOverlay(appContext)
                    if (!isTestPreview) {
                        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                            addCategory(Intent.CATEGORY_HOME)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        runCatching { appContext.startActivity(homeIntent) }
                    }
                }
            }

            card.addView(
                pillRow,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            card.addView(
                titleView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            card.addView(
                timerView,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            card.addView(
                remainingCaption,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            card.addView(
                goBackBtn,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            val maxCardWidth = minOf(
                appContext.resources.displayMetrics.widthPixels - dp(56),
                dp(360)
            )
            root.addView(
                card,
                LinearLayout.LayoutParams(
                    maxCardWidth,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )

            // Quiet emergency call link outside card (only during live blocking)
            if (!isTestPreview) {
                val emergencyLink = TextView(appContext).apply {
                    text = "Emergency Call"
                    setTextColor(Color.parseColor("#94A3B8"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                    typeface = Typeface.create(bodyFont, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    minimumHeight = dp(48)
                    setPadding(dp(20), dp(16), dp(20), dp(12))
                    setOnClickListener {
                        dismissOverlay(appContext)
                        PhoneActionsHelper.openCall(appContext)
                    }
                }
                root.addView(
                    emergencyLink,
                    LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(12)
                    }
                )
            }

            val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            } else {
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE
            }

            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                windowType,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_FULLSCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.CENTER
            }

            runCatching {
                wm.addView(root, params)
                overlayView = root
                showingTestPreview = isTestPreview
                if (!isTestPreview) {
                    startOverlayTicker(appContext)
                }
            }
        }
    }

    private fun startOverlayTicker(context: Context) {
        tickerRunnable?.let { mainHandler.removeCallbacks(it) }
        val runnable = object : Runnable {
            override fun run() {
                if (overlayView == null || showingTestPreview) return
                val active = updateOverlayTimer(context)
                if (active) {
                    mainHandler.postDelayed(this, 1000L)
                } else {
                    dismissOverlay(context)
                }
            }
        }
        tickerRunnable = runnable
        mainHandler.postDelayed(runnable, 1000L)
    }

    private fun updateOverlayTimer(context: Context): Boolean {
        val state = LocalFocusStore.refreshState(context)
        if (!state.active) return false
        timerTextView?.text = formatCleanCountdown(state.remainingSeconds)
        return true
    }

    private fun dismissOverlayImmediate(appContext: Context) {
        tickerRunnable?.let { mainHandler.removeCallbacks(it) }
        tickerRunnable = null
        val view = overlayView ?: return
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as? WindowManager
        runCatching { wm?.removeViewImmediate(view) }
        overlayView = null
        showingTestPreview = false
        timerTextView = null
        blockedAppTextView = null
    }

    fun dismissOverlay(context: Context) {
        val appContext = context.applicationContext
        mainHandler.post {
            dismissOverlayImmediate(appContext)
        }
    }
}
