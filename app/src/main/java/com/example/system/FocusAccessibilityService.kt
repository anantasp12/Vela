package com.example.system

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import com.example.LockScreenFocusActivity

class FocusAccessibilityService : AccessibilityService() {

    private var lastBlockedPackage: String = ""
    private var lastBlockedTimestampMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = serviceInfo?.apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = flags or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS or
                AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            notificationTimeout = 50
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return

        val focusState = LocalFocusStore.evaluateActiveFocus(this)
        if (!focusState.active) {
            if (FocusOverlayManager.isShowing()) {
                FocusOverlayManager.dismissOverlay(this)
            }
            return
        }

        // Collect all candidate foreground packages: event package, active root window, and visible app windows (split-screen/PiP)
        val candidates = LinkedHashSet<String>()
        event.packageName?.toString()?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }
        runCatching {
            rootInActiveWindow?.packageName?.toString()?.takeIf { it.isNotBlank() }?.let { candidates.add(it) }
        }
        runCatching {
            windows?.forEach { win ->
                val pkg = win.root?.packageName?.toString()
                if (!pkg.isNullOrBlank()) candidates.add(pkg)
            }
        }

        if (candidates.isEmpty()) return

        // Strict Mode guard against disabling Vela Focus in Android Settings
        if (focusState.strictEnforced && "com.android.settings" in candidates) {
            val eventText = event.text.joinToString(" ").lowercase()
            val className = event.className?.toString().orEmpty().lowercase()
            if (eventText.contains("vela focus") ||
                className.contains("accessibility") ||
                className.contains("installedappdetails")
            ) {
                enforceBlock(pkg = "com.android.settings", appName = "Strict Settings Lock", countAttempt = false)
                return
            }
        }

        val blockedSet = LocalFocusStore.getBlockedPackages(this)
        if (blockedSet.isEmpty()) return

        for (pkg in candidates) {
            if (pkg == packageName) continue
            if (isSystemOrAlwaysAllowed(pkg)) continue
            if (LocalFocusStore.isTemporarilyAllowedForEmergency(this, pkg)) continue
            if (pkg !in blockedSet) continue
            if (InstalledAppsManager.isPermanentlyUnblockable(this, pkg)) continue

            val appName = InstalledAppsManager.getAppName(this, pkg)
            enforceBlock(pkg = pkg, appName = appName, countAttempt = true)
            return
        }
    }

    private fun enforceBlock(pkg: String, appName: String, countAttempt: Boolean) {
        val now = System.currentTimeMillis()
        val shouldCount = countAttempt && (pkg != lastBlockedPackage || (now - lastBlockedTimestampMs) >= 1800L)
        if (shouldCount) {
            lastBlockedPackage = pkg
            lastBlockedTimestampMs = now
            LocalFocusStore.recordBlockedAttempt(this, appName)
        }

        // 1. Immediately cover the blocked app with native TYPE_APPLICATION_OVERLAY shield (cannot be blocked by Android 10-16 BAL!)
        if (Settings.canDrawOverlays(this)) {
            FocusOverlayManager.showBlockingOverlay(this, appName)
        }

        // 2. Push the blocked app out of the foreground back to Home
        performGlobalAction(GLOBAL_ACTION_HOME)

        // 3. Also launch LockScreenFocusActivity as full-screen focus shield
        val shieldIntent = Intent(this, LockScreenFocusActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP
            )
            putExtra(LockScreenFocusActivity.EXTRA_BLOCKED_APP_NAME, appName)
        }
        runCatching { startActivity(shieldIntent) }
    }

    private fun isSystemOrAlwaysAllowed(pkg: String): Boolean {
        val lower = pkg.lowercase()
        return lower == "com.android.systemui" ||
            lower == "android" ||
            lower.contains("launcher") ||
            lower.contains("inputmethod") ||
            lower.contains("keyboard") ||
            lower.contains("gboard")
    }

    override fun onInterrupt() {
        // No-op
    }
}
