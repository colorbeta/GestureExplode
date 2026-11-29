package com.gesture.explode.data

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.content.res.Resources
import android.net.Uri
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import org.xmlpull.v1.XmlPullParser
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolves in-app shortcuts for supported applications:
 * 1) System `LauncherApps` dynamic/manifest shortcuts when the app holds shortcut-host permission
 *    (default Digital Assistant or default Home Launcher).
 * 2) Target app's static `@xml/shortcuts` declared in AndroidManifest `<meta-data android:name="android.app.shortcuts">`,
 *    supporting both `<activity>` and `<activity-alias>` launcher entries.
 * 3) Curated exported deep-link shortcuts (e.g. WeChat Scan, Alipay, Bilibili) as fallback.
 */
object ShortcutResolver {

    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val MAX_SHORTCUTS = 6
    private val cache = ConcurrentHashMap<String, List<AppShortcutItem>>()

    fun clearCache() {
        cache.clear()
    }

    private data class CuratedShortcutSpec(
        val id: String,
        val labelZh: String,
        val labelEn: String,
        val intentFactory: () -> Intent
    )

    private val CURATED_SHORTCUTS: Map<String, List<CuratedShortcutSpec>> = mapOf(
        "com.tencent.mm" to listOf(
            CuratedShortcutSpec(
                id = "mm_scan",
                labelZh = "扫一扫",
                labelEn = "Scan QR",
                intentFactory = {
                    Intent()
                        .setComponent(ComponentName("com.tencent.mm", "com.tencent.mm.ui.LauncherUI"))
                        .putExtra("LauncherUI.From.Scaner.Shortcut", true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
            )
        ),
        "com.eg.android.AlipayGphone" to listOf(
            CuratedShortcutSpec(
                id = "ali_scan",
                labelZh = "扫一扫",
                labelEn = "Scan",
                intentFactory = {
                    Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?saId=10000007"))
                        .setPackage("com.eg.android.AlipayGphone")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            ),
            CuratedShortcutSpec(
                id = "ali_pay",
                labelZh = "付款码",
                labelEn = "Pay Code",
                intentFactory = {
                    Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?appId=20000056"))
                        .setPackage("com.eg.android.AlipayGphone")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            ),
            CuratedShortcutSpec(
                id = "ali_collect",
                labelZh = "收款码",
                labelEn = "Collect Money",
                intentFactory = {
                    Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?appId=20000123"))
                        .setPackage("com.eg.android.AlipayGphone")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            ),
            CuratedShortcutSpec(
                id = "ali_transit",
                labelZh = "乘车码",
                labelEn = "Transit",
                intentFactory = {
                    Intent(Intent.ACTION_VIEW, Uri.parse("alipays://platformapi/startapp?appId=200011235"))
                        .setPackage("com.eg.android.AlipayGphone")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        ),
        "tv.danmaku.bili" to listOf(
            CuratedShortcutSpec(
                id = "bili_search",
                labelZh = "搜索视频",
                labelEn = "Search",
                intentFactory = {
                    Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://search"))
                        .setPackage("tv.danmaku.bili")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            ),
            CuratedShortcutSpec(
                id = "bili_hot",
                labelZh = "热门",
                labelEn = "Trending",
                intentFactory = {
                    Intent(Intent.ACTION_VIEW, Uri.parse("bilibili://pegasus/promo"))
                        .setPackage("tv.danmaku.bili")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        )
    )

    fun queryAllHostShortcutsForProfile(
        context: Context,
        profile: UserHandle
    ): Map<String, List<ShortcutInfo>>? {
        val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps ?: return null
        return try {
            if (!la.hasShortcutHostPermission()) return null
            val query = LauncherApps.ShortcutQuery().apply {
                setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                )
            }
            la.getShortcuts(query, profile)
                .orEmpty()
                .filter { it.isEnabled }
                .groupBy { it.`package` }
        } catch (_: Exception) {
            null
        }
    }

    fun resolveForApp(
        context: Context,
        pkg: String,
        componentName: ComponentName?,
        userSerialNumber: Long,
        isChinese: Boolean,
        prefetchedHostShortcuts: Map<String, List<ShortcutInfo>>? = null
    ): List<AppShortcutItem> {
        val pm = context.packageManager
        val component = componentName ?: pm.getLaunchIntentForPackage(pkg)?.component
        val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        val hasHostPermission = prefetchedHostShortcuts != null || (la?.hasShortcutHostPermission() == true)
        val cacheKey = "${pkg}_${component?.flattenToShortString().orEmpty()}_u${userSerialNumber}_${isChinese}_h$hasHostPermission"
        cache[cacheKey]?.let { return it }

        val results = mutableListOf<AppShortcutItem>()
        val seenLabels = HashSet<String>()

        // 1. Dynamic + manifest shortcuts via LauncherApps when shortcut-host permission is held
        if (hasHostPermission) {
            queryHostShortcuts(
                context = context,
                la = la,
                pkg = pkg,
                component = component,
                userSerialNumber = userSerialNumber,
                prefetchedHostShortcuts = prefetchedHostShortcuts,
                out = results,
                seenLabels = seenLabels
            )
        } else if (component != null) {
            // 2. Parse static `@xml/shortcuts` from target launcher activity or <activity-alias> metadata
            parseManifestShortcuts(pm, pkg, component, results, seenLabels)
        }

        // 3. Append curated deep-links / shortcuts as fallback when host permission is missing or returned nothing
        if ((!hasHostPermission || results.isEmpty()) && results.size < MAX_SHORTCUTS) {
            CURATED_SHORTCUTS[pkg].orEmpty().forEach { spec ->
                if (results.size >= MAX_SHORTCUTS) return@forEach
                val label = if (isChinese) spec.labelZh else spec.labelEn
                if (seenLabels.add(label.lowercase())) {
                    val launchableIntent = prepareLaunchableIntent(pm, spec.intentFactory(), pkg)
                    if (launchableIntent != null) {
                        results.add(
                            AppShortcutItem(
                                id = spec.id,
                                label = label,
                                intent = launchableIntent,
                                iconPackageName = pkg
                            )
                        )
                    }
                }
            }
        }

        val finalShortcuts = results.take(MAX_SHORTCUTS)
        cache[cacheKey] = finalShortcuts
        return finalShortcuts
    }

    private fun queryHostShortcuts(
        context: Context,
        la: LauncherApps?,
        pkg: String,
        component: ComponentName?,
        userSerialNumber: Long,
        prefetchedHostShortcuts: Map<String, List<ShortcutInfo>>?,
        out: MutableList<AppShortcutItem>,
        seenLabels: MutableSet<String>
    ) {
        try {
            val pkgInfos = if (prefetchedHostShortcuts != null) {
                prefetchedHostShortcuts[pkg].orEmpty()
            } else {
                val service = la ?: return
                if (!service.hasShortcutHostPermission()) return
                val um = context.getSystemService(Context.USER_SERVICE) as? UserManager
                val userHandle = if (userSerialNumber != 0L && um != null) {
                    um.getUserForSerialNumber(userSerialNumber) ?: Process.myUserHandle()
                } else {
                    Process.myUserHandle()
                }
                val query = LauncherApps.ShortcutQuery().apply {
                    setPackage(pkg)
                    setQueryFlags(
                        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                            LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                    )
                }
                service.getShortcuts(query, userHandle).orEmpty().filter { it.isEnabled }
            }

            if (pkgInfos.isEmpty()) return

            // Keep shortcuts tied to this launcher component (or unscoped), falling back to all
            // package shortcuts so <activity-alias> launchers still receive dynamic shortcuts.
            val activityMatched = if (component != null) {
                pkgInfos.filter { it.activity == null || it.activity == component }
            } else {
                pkgInfos
            }
            val chosen = activityMatched.ifEmpty { pkgInfos }

            for (si in chosen.sortedWith(compareBy<ShortcutInfo>({ !it.isDeclaredInManifest }, { it.rank }))) {
                val label = (si.shortLabel ?: si.longLabel)?.toString()?.trim().orEmpty()
                if (label.isEmpty() || !seenLabels.add(label.lowercase())) continue
                val fallbackIntent = si.intent ?: Intent(Intent.ACTION_MAIN).setPackage(pkg)
                out.add(
                    AppShortcutItem(
                        id = si.id,
                        label = label,
                        intent = fallbackIntent,
                        iconPackageName = pkg,
                        launcherShortcutId = si.id,
                        userSerialNumber = userSerialNumber,
                        shortcutInfo = si
                    )
                )
                if (out.size >= MAX_SHORTCUTS) break
            }
        } catch (_: Exception) {
        }
    }

    private fun parseManifestShortcuts(
        pm: PackageManager,
        pkg: String,
        component: ComponentName,
        out: MutableList<AppShortcutItem>,
        seenLabels: MutableSet<String>
    ) {
        val xmlResIds = collectShortcutXmlResIds(pm, pkg, component)
        if (xmlResIds.isEmpty()) return

        val targetRes = try {
            pm.getResourcesForApplication(pkg)
        } catch (_: Exception) {
            return
        }

        for (xmlResId in xmlResIds) {
            if (out.size >= MAX_SHORTCUTS) break
            parseXmlResource(pm, pkg, targetRes, xmlResId, out, seenLabels)
        }
    }

    private fun collectShortcutXmlResIds(
        pm: PackageManager,
        pkg: String,
        component: ComponentName
    ): List<Int> {
        val xmlResIds = linkedSetOf<Int>()
        try {
            val launcherIntent = Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(pkg)
            val resolveInfos = pm.queryIntentActivities(
                launcherIntent,
                PackageManager.ResolveInfoFlags.of(PackageManager.GET_META_DATA.toLong())
            )
            // Prioritize the exact launcher component (including <activity-alias>) first
            for (ri in resolveInfos) {
                val ai = ri.activityInfo ?: continue
                if (ai.name == component.className) {
                    val resId = ai.metaData?.getInt("android.app.shortcuts", 0) ?: 0
                    if (resId != 0) xmlResIds.add(resId)
                }
            }
            if (xmlResIds.isEmpty()) {
                for (ri in resolveInfos) {
                    val resId = ri.activityInfo?.metaData?.getInt("android.app.shortcuts", 0) ?: 0
                    if (resId != 0) xmlResIds.add(resId)
                }
            }
        } catch (_: Exception) {
        }

        if (xmlResIds.isEmpty()) {
            try {
                val ai = pm.getActivityInfo(
                    component,
                    PackageManager.ComponentInfoFlags.of(PackageManager.GET_META_DATA.toLong())
                )
                val resId = ai.metaData?.getInt("android.app.shortcuts", 0) ?: 0
                if (resId != 0) xmlResIds.add(resId)
            } catch (_: Exception) {
            }
        }
        return xmlResIds.toList()
    }

    private fun parseXmlResource(
        pm: PackageManager,
        pkg: String,
        targetRes: Resources,
        xmlResId: Int,
        out: MutableList<AppShortcutItem>,
        seenLabels: MutableSet<String>
    ) {
        try {
            val parser = targetRes.getXml(xmlResId)
            var currentId = ""
            var currentLabel = ""
            var currentEnabled = true
            var currentIconRes = 0
            var currentIntent: Intent? = null
            var insideShortcut = false

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT && out.size < MAX_SHORTCUTS) {
                when (eventType) {
                    XmlPullParser.START_TAG -> when (parser.name) {
                        "shortcut" -> {
                            insideShortcut = true
                            currentId = parser.getAttributeValue(ANDROID_NS, "shortcutId").orEmpty()
                            currentEnabled = parser.getAttributeBooleanValue(ANDROID_NS, "enabled", true)
                            currentIconRes = parser.getAttributeResourceValue(ANDROID_NS, "icon", 0)
                            val shortRes = parser.getAttributeResourceValue(ANDROID_NS, "shortcutShortLabel", 0)
                            val longRes = parser.getAttributeResourceValue(ANDROID_NS, "shortcutLongLabel", 0)
                            currentLabel = resolveLabel(
                                targetRes,
                                shortRes,
                                parser.getAttributeValue(ANDROID_NS, "shortcutShortLabel"),
                                longRes,
                                parser.getAttributeValue(ANDROID_NS, "shortcutLongLabel")
                            )
                            currentIntent = null
                        }
                        "intent" -> if (insideShortcut && currentEnabled) {
                            val action = parser.getAttributeValue(ANDROID_NS, "action") ?: Intent.ACTION_VIEW
                            val targetPkg = parser.getAttributeValue(ANDROID_NS, "targetPackage") ?: pkg
                            val rawCls = parser.getAttributeValue(ANDROID_NS, "targetClass")
                            val targetCls = when {
                                rawCls.isNullOrBlank() -> null
                                rawCls.startsWith(".") -> "$targetPkg$rawCls"
                                else -> rawCls
                            }
                            val dataUri = parser.getAttributeValue(ANDROID_NS, "data")
                            val intent = Intent(action).apply {
                                if (!dataUri.isNullOrBlank()) {
                                    data = Uri.parse(dataUri)
                                }
                                if (!targetCls.isNullOrBlank()) {
                                    setComponent(ComponentName(targetPkg, targetCls))
                                } else {
                                    setPackage(targetPkg)
                                }
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                            }
                            currentIntent = intent
                        }
                        "categories" -> if (insideShortcut && currentIntent != null) {
                            val categoryName = parser.getAttributeValue(ANDROID_NS, "name")
                            if (!categoryName.isNullOrBlank()) {
                                currentIntent?.addCategory(categoryName)
                            }
                        }
                        "extra" -> if (insideShortcut && currentIntent != null) {
                            val name = parser.getAttributeValue(ANDROID_NS, "name")
                            val value = parser.getAttributeValue(ANDROID_NS, "value")
                            if (!name.isNullOrBlank() && value != null) {
                                when {
                                    value.equals("true", ignoreCase = true) -> currentIntent?.putExtra(name, true)
                                    value.equals("false", ignoreCase = true) -> currentIntent?.putExtra(name, false)
                                    else -> {
                                        val asInt = value.toIntOrNull()
                                        if (asInt != null) currentIntent?.putExtra(name, asInt)
                                        else currentIntent?.putExtra(name, value)
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> if (parser.name == "shortcut" && insideShortcut) {
                        val rawIntent = currentIntent
                        val launchable = if (currentEnabled && currentLabel.isNotBlank() && rawIntent != null) {
                            prepareLaunchableIntent(pm, rawIntent, pkg)
                        } else {
                            null
                        }
                        if (launchable != null && seenLabels.add(currentLabel.lowercase())) {
                            out.add(
                                AppShortcutItem(
                                    id = currentId.ifBlank { currentLabel },
                                    label = currentLabel,
                                    intent = launchable,
                                    iconPackageName = pkg,
                                    iconResId = currentIconRes
                                )
                            )
                        }
                        insideShortcut = false
                    }
                }
                eventType = parser.next()
            }
        } catch (_: Exception) {
        }
    }

    private fun resolveLabel(
        res: Resources,
        shortRes: Int,
        shortAttr: String?,
        longRes: Int,
        longAttr: String?
    ): String {
        val candidates = listOf(
            shortRes to shortAttr,
            longRes to longAttr
        )
        for ((resId, raw) in candidates) {
            if (resId != 0) {
                try {
                    val str = res.getString(resId).trim()
                    if (str.isNotEmpty()) return str
                } catch (_: Exception) {
                }
            }
            if (!raw.isNullOrBlank() && !raw.startsWith("@")) {
                return raw.trim()
            }
        }
        return ""
    }

    private fun prepareLaunchableIntent(
        pm: PackageManager,
        intent: Intent,
        expectedPkg: String
    ): Intent? {
        return try {
            val component = intent.component
            if (component != null) {
                val ai = try {
                    pm.getActivityInfo(component, PackageManager.ComponentInfoFlags.of(0L))
                } catch (_: Exception) {
                    pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
                        .firstOrNull()?.activityInfo
                }
                if (ai != null && ai.enabled && ai.exported && ai.packageName == expectedPkg && ai.permission.isNullOrEmpty()) {
                    intent
                } else {
                    null
                }
            } else {
                val matches = pm.queryIntentActivities(intent, PackageManager.ResolveInfoFlags.of(0L))
                val matchAi = matches.firstOrNull { ri ->
                    val ai = ri.activityInfo ?: return@firstOrNull false
                    ai.enabled && ai.exported && ai.packageName == expectedPkg && ai.permission.isNullOrEmpty()
                }?.activityInfo ?: return null
                Intent(intent).setComponent(ComponentName(matchAi.packageName, matchAi.name))
            }
        } catch (_: Exception) {
            null
        }
    }
}
