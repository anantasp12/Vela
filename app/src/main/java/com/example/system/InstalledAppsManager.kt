package com.example.system

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Telephony
import android.telecom.TelecomManager
import com.example.data.AppCategory
import com.example.data.AppProtectionStatus
import com.example.data.InstalledAppInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object InstalledAppsManager {

    private val govPackageKeywords = listOf(
        "digilocker", "umang", "maadhaar", "uidai", "mygov", "nic.in", "gov.in",
        "parivahan", "mparivahan", "aarogyasetu", "cowin", "incometax", "epfo",
        "passportseva", "irctc", "bhim", "npci", ".gov.", "gov.uk", "usa.gov",
        "id.me", "civic", "egov", "seva", "aadhaar", "voter", "eci."
    )

    private val govNameKeywords = listOf(
        "digilocker", "umang", "maadhaar", "aadhaar", "mygov", "parivahan",
        "aarogya setu", "passport seva", "income tax", "epfo", "government",
        "civic", "national id", "e-governance", "voter helpline"
    )

    private val aiPackageKeywords = listOf(
        "com.google.android.apps.bard",
        "com.openai.chatgpt",
        "com.anthropic.claude",
        "ai.perplexity",
        "com.microsoft.copilot",
        "com.deepseek",
        "ai.x.grok",
        "com.poe.android",
        "ai.character",
        "com.inflection.pi",
        "com.meta.ai",
        "com.google.android.apps.googleassistant",
        "com.aistudio.velafocus"
    )

    private val aiNameKeywords = listOf(
        "vela ai", "vela focus", "gemini", "chatgpt", "claude", "perplexity",
        "copilot", "deepseek", "grok", "meta ai", "poe", "assistant"
    )

    private val callSmsPackageKeywords = listOf(
        "dialer", "telecom", "incallui", "android.phone", "messaging",
        "android.mms", "contacts", "emergency", "cellbroadcast"
    )

    private val socialKeywords = listOf(
        "instagram", "facebook", "snapchat", "twitter", "x.android", "tiktok",
        "musically", "reddit", "pinterest", "threads", "discord", "telegram",
        "tumblr", "linkedin", "sharechat", "moj"
    )

    private val videoKeywords = listOf(
        "youtube", "netflix", "primevideo", "hotstar", "disney", "twitch",
        "hulu", "vimeo", "jio.media", "sonyliv", "zee5", "mxplayer", "bilibili"
    )

    private val gameKeywords = listOf(
        "game", "pubg", "freefire", "roblox", "minecraft", "supercell",
        "clash", "candycrush", "ludo", "chess", "bgmi", "codm", "genshin",
        "subwaysurf", "brawlstars", "ea.gp", "gameloft", "miniclip", "playgames"
    )

    suspend fun loadInstalledApps(context: Context): List<InstalledAppInfo> = withContext(Dispatchers.IO) {
        val pm = context.packageManager
        val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
            addCategory(Intent.CATEGORY_LAUNCHER)
        }

        val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(mainIntent, 0)
        }

        val essentialCallSmsPackages = resolveEssentialCallSmsPackages(context, pm)
        val seenPackages = HashSet<String>()
        val result = mutableListOf<InstalledAppInfo>()

        for (info in resolved) {
            val pkg = info.activityInfo?.packageName ?: continue
            if (pkg == context.packageName) continue
            if (!seenPackages.add(pkg)) continue

            val appName = info.loadLabel(pm)?.toString()?.trim().orEmpty().ifBlank { pkg }
            val appInfo = info.activityInfo?.applicationInfo
            val icon = runCatching { info.loadIcon(pm) }.getOrNull()

            val protection = classifyProtection(
                packageName = pkg,
                appName = appName,
                essentialCallSmsPackages = essentialCallSmsPackages,
                selfPackage = context.packageName
            )
            val category = classifyCategory(pkg, appInfo, protection)

            result.add(
                InstalledAppInfo(
                    packageName = pkg,
                    appName = appName,
                    category = category,
                    protectionStatus = protection,
                    icon = icon
                )
            )
        }

        result.sortedWith(
            compareBy<InstalledAppInfo> { !it.canBeBlocked }
                .thenBy { it.appName.lowercase() }
        )
    }

    fun isPermanentlyUnblockable(context: Context, packageName: String): Boolean {
        if (packageName == context.packageName) return true
        val lowerPkg = packageName.lowercase()
        if (lowerPkg == "com.android.systemui" || lowerPkg == "android") return true
        val pm = context.packageManager
        val appName = runCatching {
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info)?.toString().orEmpty()
        }.getOrDefault("")
        val essential = resolveEssentialCallSmsPackages(context, pm)
        return classifyProtection(packageName, appName, essential, context.packageName) != AppProtectionStatus.BLOCKABLE
    }

    fun getAppName(context: Context, packageName: String): String {
        return runCatching {
            val pm = context.packageManager
            val info = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(info)?.toString()?.trim().orEmpty()
        }.getOrDefault("").ifBlank { packageName }
    }

    private fun resolveEssentialCallSmsPackages(
        context: Context,
        pm: PackageManager
    ): Set<String> {
        val packages = mutableSetOf<String>()
        runCatching {
            val tm = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            tm?.defaultDialerPackage?.let { packages.add(it) }
        }
        runCatching {
            Telephony.Sms.getDefaultSmsPackage(context)?.let { packages.add(it) }
        }
        runCatching {
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:123"))
            pm.queryIntentActivities(dialIntent, 0).forEach {
                it.activityInfo?.packageName?.let { pkg -> packages.add(pkg) }
            }
        }
        runCatching {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:123"))
            pm.queryIntentActivities(smsIntent, 0).forEach {
                it.activityInfo?.packageName?.let { pkg -> packages.add(pkg) }
            }
        }
        return packages
    }

    private fun classifyProtection(
        packageName: String,
        appName: String,
        essentialCallSmsPackages: Set<String>,
        selfPackage: String
    ): AppProtectionStatus {
        val lowerPkg = packageName.lowercase()
        val lowerName = appName.lowercase()

        if (packageName == selfPackage) return AppProtectionStatus.ALWAYS_OPEN_AI

        if (packageName in essentialCallSmsPackages ||
            callSmsPackageKeywords.any { it in lowerPkg } ||
            lowerName == "phone" || lowerName == "messages" || lowerName == "contacts"
        ) {
            return AppProtectionStatus.ALWAYS_OPEN_CALL_SMS
        }

        if (govPackageKeywords.any { it in lowerPkg } ||
            govNameKeywords.any { it in lowerName }
        ) {
            return AppProtectionStatus.ALWAYS_OPEN_GOV
        }

        if (aiPackageKeywords.any { it in lowerPkg } ||
            aiNameKeywords.any { it in lowerName }
        ) {
            return AppProtectionStatus.ALWAYS_OPEN_AI
        }

        return AppProtectionStatus.BLOCKABLE
    }

    private fun classifyCategory(
        packageName: String,
        appInfo: ApplicationInfo?,
        protection: AppProtectionStatus
    ): AppCategory {
        if (protection != AppProtectionStatus.BLOCKABLE) return AppCategory.ESSENTIAL
        val lowerPkg = packageName.lowercase()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && appInfo != null) {
            when (appInfo.category) {
                ApplicationInfo.CATEGORY_GAME -> return AppCategory.GAMES
                ApplicationInfo.CATEGORY_SOCIAL -> return AppCategory.SOCIAL
                ApplicationInfo.CATEGORY_VIDEO -> return AppCategory.VIDEO
            }
        }

        return when {
            gameKeywords.any { it in lowerPkg } -> AppCategory.GAMES
            socialKeywords.any { it in lowerPkg } -> AppCategory.SOCIAL
            videoKeywords.any { it in lowerPkg } -> AppCategory.VIDEO
            else -> AppCategory.OTHER
        }
    }
}
