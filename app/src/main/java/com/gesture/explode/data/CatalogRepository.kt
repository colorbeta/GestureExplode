package com.gesture.explode.data

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.content.pm.ShortcutInfo
import android.database.ContentObserver
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import java.util.Locale

fun detectDeviceBrand(): DeviceBrand {
    val fingerprint = "${Build.MANUFACTURER} ${Build.BRAND}".lowercase(Locale.ROOT)
    return when {
        fingerprint.contains("samsung") -> DeviceBrand.SAMSUNG
        fingerprint.contains("xiaomi") || fingerprint.contains("redmi") || fingerprint.contains("poco") -> DeviceBrand.XIAOMI
        fingerprint.contains("oppo") || fingerprint.contains("oneplus") || fingerprint.contains("realme") -> DeviceBrand.OPLUS
        fingerprint.contains("vivo") || fingerprint.contains("iqoo") -> DeviceBrand.VIVO
        fingerprint.contains("huawei") || fingerprint.contains("honor") -> DeviceBrand.HUAWEI_HONOR
        else -> DeviceBrand.PIXEL_AOSP
    }
}

class CatalogRepository(context: Context) {
    private val appContext = context.applicationContext
    private val launcherApps = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
    private val userManager = appContext.getSystemService(Context.USER_SERVICE) as? UserManager

    fun resolveUserHandle(userSerialNumber: Long): UserHandle? {
        if (userSerialNumber == 0L) return Process.myUserHandle()
        val um = userManager ?: return Process.myUserHandle()
        return um.getUserForSerialNumber(userSerialNumber)
    }

    fun registerAppChangesCallback(onChanged: () -> Unit): AutoCloseable {
        val la = launcherApps ?: return AutoCloseable { }
        val callback = object : LauncherApps.Callback() {
            override fun onPackageRemoved(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackageAdded(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackageChanged(packageName: String?, user: UserHandle?) = onChanged()
            override fun onPackagesAvailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = onChanged()
            override fun onPackagesUnavailable(packageNames: Array<out String>?, user: UserHandle?, replacing: Boolean) = onChanged()
            override fun onShortcutsChanged(packageName: String, shortcuts: MutableList<ShortcutInfo>, user: UserHandle) = onChanged()
        }
        la.registerCallback(callback, Handler(Looper.getMainLooper()))
        return AutoCloseable {
            try {
                la.unregisterCallback(callback)
            } catch (_: Exception) {
            }
        }
    }

    fun registerContactsObserver(onChanged: () -> Unit): AutoCloseable {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return AutoCloseable { }
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                onChanged()
            }
        }
        appContext.contentResolver.registerContentObserver(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            true,
            observer
        )
        return AutoCloseable {
            try {
                appContext.contentResolver.unregisterContentObserver(observer)
            } catch (_: Exception) {
            }
        }
    }

    fun loadInstalledApps(isChinese: Boolean = Locale.getDefault().language == "zh"): List<SearchItem> {
        val pm = appContext.packageManager
        val iconPackPackages = detectIconPackPackages(pm)
        val myProfile = Process.myUserHandle()
        val um = userManager
        val la = launcherApps

        val items = mutableListOf<SearchItem>()
        val seenKeys = HashSet<String>()

        if (la != null && um != null) {
            val profiles = try {
                um.userProfiles
            } catch (_: Exception) {
                listOf(myProfile)
            }
            for (profile in profiles) {
                val userSerial = um.getSerialNumberForUser(profile)
                val isSecondary = profile != myProfile
                val hostShortcuts = ShortcutResolver.queryAllHostShortcutsForProfile(appContext, profile)
                val activities = try {
                    la.getActivityList(null, profile)
                } catch (_: Exception) {
                    emptyList()
                }
                for (info in activities) {
                    val component = info.componentName
                    val pkg = component.packageName
                    val name = info.label.toString().ifBlank { pkg }
                    val appFlags = info.applicationInfo.flags
                    val isSystemApp = (appFlags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                        (appFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                    val type = classifyPackageType(pkg, name, isSystemApp, iconPackPackages)
                    val shortcuts = if (type == SearchItemType.APP) {
                        ShortcutResolver.resolveForApp(
                            context = appContext,
                            pkg = pkg,
                            componentName = component,
                            userSerialNumber = userSerial,
                            isChinese = isChinese,
                            prefetchedHostShortcuts = hostShortcuts
                        )
                    } else {
                        emptyList()
                    }
                    val item = SearchItem(
                        title = name,
                        subtitle = "",
                        pinyinIndex = PinyinIndex.build(name),
                        launchData = pkg,
                        type = type,
                        aliases = if (type == SearchItemType.APP) lookupAppAliases(pkg, name) else emptyList(),
                        componentName = component,
                        userSerialNumber = userSerial,
                        isSecondaryProfile = isSecondary,
                        shortcuts = shortcuts
                    )
                    if (seenKeys.add(item.uniqueKey)) {
                        items.add(item)
                    }
                }
            }
        }

        // Fallback to PackageManager if LauncherApps returned nothing
        if (items.isEmpty()) {
            val intent = Intent(Intent.ACTION_MAIN, null).apply { addCategory(Intent.CATEGORY_LAUNCHER) }
            val resolveInfos = pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
            for (ri in resolveInfos) {
                val ai = ri.activityInfo ?: continue
                val pkg = ai.packageName
                val component = ComponentName(pkg, ai.name)
                val name = ri.loadLabel(pm).toString().ifBlank { pkg }
                val appFlags = ai.applicationInfo?.flags ?: 0
                val isSystemApp = (appFlags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (appFlags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val type = classifyPackageType(pkg, name, isSystemApp, iconPackPackages)
                val shortcuts = if (type == SearchItemType.APP) {
                    ShortcutResolver.resolveForApp(appContext, pkg, component, 0L, isChinese)
                } else {
                    emptyList()
                }
                val item = SearchItem(
                    title = name,
                    subtitle = "",
                    pinyinIndex = PinyinIndex.build(name),
                    launchData = pkg,
                    type = type,
                    aliases = if (type == SearchItemType.APP) lookupAppAliases(pkg, name) else emptyList(),
                    componentName = component,
                    shortcuts = shortcuts
                )
                if (seenKeys.add(item.uniqueKey)) {
                    items.add(item)
                }
            }
        }

        return items
    }

    fun loadSystemSettingsItems(isChinese: Boolean, brand: DeviceBrand): List<SearchItem> {
        val pm = appContext.packageManager
        val specs = buildBrandSpecificSettings(pm, brand) + buildCommonSettings(brand)
        val seenTitles = hashSetOf<String>()
        val result = mutableListOf<SearchItem>()

        for (spec in specs) {
            val name = if (isChinese) spec.titleZh else spec.titleEn
            if (!seenTitles.add(name)) continue
            val resolved = resolveFirstLaunchableIntent(pm, spec.intentCandidates) ?: continue
            val launchTag = resolved.action ?: resolved.component?.flattenToShortString() ?: name
            result.add(
                SearchItem(
                    title = name,
                    subtitle = "",
                    pinyinIndex = PinyinIndex.build(name),
                    launchData = launchTag,
                    type = SearchItemType.SYSTEM_ACTION,
                    aliases = spec.aliases,
                    resolvedIntent = resolved
                )
            )
        }
        return result
    }

    fun loadContacts(isChinese: Boolean): List<SearchItem> {
        if (ContextCompat.checkSelfPermission(appContext, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return emptyList()
        }

        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI
        )

        val groupedByContact = linkedMapOf<String, MutableList<RawPhoneRecord>>()

        appContext.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
            while (cursor.moveToNext()) {
                val name = cursor.getString(0)?.trim() ?: ""
                val num = cursor.getString(1)?.trim() ?: ""
                val id = cursor.getString(2) ?: ""
                val type = cursor.getInt(3)
                val label = cursor.getString(4)
                val photoUri = cursor.getString(5)

                if (name.isNotEmpty() && num.isNotEmpty()) {
                    val normalized = normalizePhoneNumber(num)
                    if (normalized.isNotEmpty()) {
                        val key = if (id.isNotEmpty()) id else name
                        val bucket = groupedByContact.getOrPut(key) { mutableListOf() }
                        if (bucket.none { it.normalizedNumber == normalized }) {
                            bucket.add(
                                RawPhoneRecord(
                                    contactId = id,
                                    displayName = name,
                                    rawNumber = num,
                                    normalizedNumber = normalized,
                                    phoneType = type,
                                    customLabel = label,
                                    photoUri = photoUri
                                )
                            )
                        }
                    }
                }
            }
        }

        val results = mutableListOf<SearchItem>()
        for ((_, records) in groupedByContact) {
            val hasMultipleNumbers = records.size > 1
            for (record in records) {
                val displayTitle = if (hasMultipleNumbers) {
                    val typeLabel = formatPhoneTypeLabel(appContext, record.phoneType, record.customLabel, isChinese)
                    "${record.displayName} ($typeLabel)"
                } else {
                    record.displayName
                }
                results.add(
                    SearchItem(
                        title = displayTitle,
                        subtitle = record.rawNumber,
                        pinyinIndex = PinyinIndex.build(displayTitle),
                        launchData = record.rawNumber,
                        type = SearchItemType.CONTACT,
                        contactId = record.contactId,
                        photoUri = record.photoUri,
                        phoneNumber = record.rawNumber
                    )
                )
            }
        }
        return results
    }

    private fun classifyPackageType(
        pkg: String,
        name: String,
        isSystemApp: Boolean,
        iconPackPackages: Set<String>
    ): SearchItemType = when {
        pkg == "com.android.settings" || (isSystemApp && pkg.contains("settings", ignoreCase = true)) -> SearchItemType.SETTINGS
        pkg in iconPackPackages || isIconPackHeuristic(pkg, name) -> SearchItemType.ICON_PACK
        else -> SearchItemType.APP
    }

    private data class RawPhoneRecord(
        val contactId: String,
        val displayName: String,
        val rawNumber: String,
        val normalizedNumber: String,
        val phoneType: Int,
        val customLabel: String?,
        val photoUri: String?
    )

    private data class SettingSpec(
        val titleZh: String,
        val titleEn: String,
        val aliases: List<String>,
        val intentCandidates: List<() -> Intent>
    )

    companion object {
        private val APP_ALIAS_RULES_BY_PKG: List<Pair<String, List<String>>> = listOf(
            "org.telegram" to listOf("tg", "telegram"),
            "tw.nekomimi.nekogram" to listOf("tg", "telegram"),
            "com.exteragram" to listOf("tg", "telegram"),
            "org.thunderdog.challegram" to listOf("tg", "tgx", "telegram"),
            "uz.unnarsx.cherrygram" to listOf("tg", "telegram"),
            "com.tencent.mm" to listOf("wc", "wx", "vx", "wechat", "weixin"),
            "com.whatsapp" to listOf("wa", "whatsapp"),
            "com.tencent.mobileqq" to listOf("qq"),
            "com.tencent.tim" to listOf("tim"),
            "com.discord" to listOf("dc", "discord"),
            "com.twitter.android" to listOf("x", "tw", "twitter"),
            "com.instagram.android" to listOf("ig", "ins"),
            "com.facebook.katana" to listOf("fb"),
            "com.facebook.orca" to listOf("fbm", "messenger"),
            "jp.naver.line.android" to listOf("line"),
            "org.thoughtcrime.securesms" to listOf("signal"),
            "com.xingin.xhs" to listOf("xhs"),
            "com.sina.weibo" to listOf("wb", "weibo"),
            "com.zhihu.android" to listOf("zh", "zhihu"),
            "com.douban.frodo" to listOf("douban"),
            "com.alibaba.android.rimet" to listOf("dd", "dingtalk"),
            "com.ss.android.lark" to listOf("fs", "lark", "feishu"),
            "com.tencent.wework" to listOf("qywx", "wework"),
            "com.google.android.youtube" to listOf("yt", "ytb", "youtube"),
            "app.revanced.android.youtube" to listOf("yt", "ytb", "youtube"),
            "com.vanced.android.youtube" to listOf("yt", "ytb", "youtube"),
            "com.google.android.apps.youtube.music" to listOf("ytm"),
            "tv.danmaku.bili" to listOf("bl", "bili", "bilibili"),
            "com.bilibili" to listOf("bl", "bili", "bilibili"),
            "com.ss.android.ugc.aweme" to listOf("dy", "douyin"),
            "com.zhiliaoapp.musically" to listOf("tt", "tiktok"),
            "com.ss.android.ugc.trill" to listOf("tt", "tiktok"),
            "com.spotify.music" to listOf("sp", "spotify"),
            "com.netease.cloudmusic" to listOf("wyy", "ncm"),
            "com.tencent.qqmusic" to listOf("qqyy"),
            "com.netflix.mediaclient" to listOf("nf", "netflix"),
            "com.qiyi.video" to listOf("aqy", "iqiyi"),
            "com.tencent.qqlive" to listOf("txsp"),
            "com.youku.phone" to listOf("yk", "youku"),
            "com.eg.android.AlipayGphone" to listOf("zfb", "alipay"),
            "com.taobao.taobao" to listOf("tb", "taobao"),
            "com.jingdong.app.mall" to listOf("jd", "jingdong"),
            "com.xunmeng.pinduoduo" to listOf("pdd"),
            "com.taobao.idlefish" to listOf("xy", "xianyu"),
            "com.sankuai.meituan" to listOf("mt", "meituan"),
            "me.ele" to listOf("elm"),
            "com.sdu.didi.psnger" to listOf("dd", "didi"),
            "com.autonavi.minimap" to listOf("gd", "gaode", "amap"),
            "com.baidu.BaiduMap" to listOf("bddt"),
            "com.google.android.apps.maps" to listOf("gmap"),
            "ctrip.android.view" to listOf("xc", "ctrip"),
            "com.MobileTicket" to listOf("12306"),
            "com.openai.chatgpt" to listOf("gpt", "cgpt"),
            "com.deepseek.chat" to listOf("ds", "deepseek"),
            "com.github.android" to listOf("gh", "github"),
            "com.google.android.gm" to listOf("gmail"),
            "com.android.chrome" to listOf("chrome"),
            "com.microsoft.emmx" to listOf("edge"),
            "org.mozilla.firefox" to listOf("ff", "firefox"),
            "com.coolapk.market" to listOf("ka", "coolapk"),
            "com.baidu.netdisk" to listOf("bdwp"),
            "com.alicloud.databox" to listOf("alyp"),
            "com.quark.browser" to listOf("kk", "quark"),
            "cn.wps.moffice" to listOf("wps"),
            "com.dropbox.android" to listOf("db", "dropbox"),
            "com.x8bit.bitwarden" to listOf("bw", "bitwarden"),
            "com.microsoft.skydrive" to listOf("od", "onedrive"),
            "com.microsoft.office.outlook" to listOf("ol", "outlook"),
            "md.obsidian" to listOf("ob", "obsidian"),
            "com.reddit.frontpage" to listOf("rd", "reddit"),
            "org.localsend.localsend_app" to listOf("ls", "localsend"),
            "net.blip.android" to listOf("blip"),
            "com.agilebits.onepassword" to listOf("1p", "1password"),
            "com.v2ray.ang" to listOf("v2", "v2ray"),
            "com.github.kr328.clash" to listOf("clash"),
            "com.follow.clash" to listOf("fc", "clash"),
            "io.nekohasekai.sfa" to listOf("singbox"),
            "moe.nb4a" to listOf("neko"),
            "com.samsung.android.goodlock" to listOf("gl", "goodlock"),
            "com.samsung.android.spay" to listOf("spay")
        )

        private val APP_ALIAS_RULES_BY_NAME: List<Pair<String, List<String>>> = listOf(
            "telegram" to listOf("tg"),
            "youtube" to listOf("yt", "ytb"),
            "wechat" to listOf("wc", "wx", "vx"),
            "微信" to listOf("wc", "wx", "vx"),
            "whatsapp" to listOf("wa"),
            "instagram" to listOf("ig", "ins"),
            "facebook" to listOf("fb"),
            "twitter" to listOf("tw", "x"),
            "discord" to listOf("dc"),
            "spotify" to listOf("sp"),
            "netflix" to listOf("nf"),
            "tiktok" to listOf("tt"),
            "bilibili" to listOf("bl", "bili"),
            "哔哩哔哩" to listOf("bl", "bili"),
            "chatgpt" to listOf("gpt"),
            "deepseek" to listOf("ds"),
            "github" to listOf("gh"),
            "alipay" to listOf("zfb"),
            "支付宝" to listOf("zfb"),
            "dropbox" to listOf("db"),
            "bitwarden" to listOf("bw"),
            "onedrive" to listOf("od")
        )

        private val ICON_PACK_INTENT_ACTIONS = listOf(
            "org.adw.launcher.THEMES",
            "com.novalauncher.THEME",
            "com.teslacoilsw.launcher.THEME",
            "com.anddoes.launcher.THEME",
            "com.gau.go.launcherex.theme",
            "com.fede.launcher.THEME_ICONPACK",
            "app.lawnchair.icons.THEMED_ICON",
            "com.dlto.atom.launcher.THEME",
            "com.lge.launcher2.THEME",
            "com.sonymobile.home.ICON_PACK"
        )

        private fun lookupAppAliases(packageName: String, appName: String): List<String> {
            val pkgLower = packageName.lowercase(Locale.ROOT)
            val nameLower = appName.lowercase(Locale.ROOT)
            val result = linkedSetOf<String>()

            for ((pkgPrefix, aliases) in APP_ALIAS_RULES_BY_PKG) {
                if (pkgLower == pkgPrefix || pkgLower.startsWith("$pkgPrefix.")) {
                    result.addAll(aliases)
                }
            }
            for ((nameKey, aliases) in APP_ALIAS_RULES_BY_NAME) {
                if (nameLower.contains(nameKey)) {
                    result.addAll(aliases)
                }
            }
            return result.toList()
        }

        private fun resolveFirstLaunchableIntent(pm: PackageManager, candidates: List<() -> Intent>): Intent? {
            for (factory in candidates) {
                val candidate = factory()
                val comp = candidate.component
                val targetPkg = candidate.`package`
                when {
                    comp != null -> {
                        val ai = try {
                            pm.getActivityInfo(comp, PackageManager.ComponentInfoFlags.of(0L))
                        } catch (_: Exception) {
                            try {
                                pm.queryIntentActivities(
                                    candidate,
                                    PackageManager.ResolveInfoFlags.of(0L)
                                ).firstOrNull()?.activityInfo
                            } catch (_: Exception) {
                                null
                            }
                        }
                        if (ai != null && ai.enabled && ai.exported && ai.permission.isNullOrEmpty()) {
                            return candidate
                        }
                    }
                    !targetPkg.isNullOrEmpty() -> {
                        val matches = try {
                            pm.queryIntentActivities(candidate, PackageManager.ResolveInfoFlags.of(0L))
                        } catch (_: Exception) {
                            emptyList()
                        }
                        val matchAi = matches.firstOrNull { ri ->
                            val ai = ri.activityInfo ?: return@firstOrNull false
                            ai.enabled && ai.exported && ai.packageName == targetPkg && ai.permission.isNullOrEmpty()
                        }?.activityInfo
                        if (matchAi != null) {
                            return Intent(candidate).setComponent(ComponentName(matchAi.packageName, matchAi.name))
                        }
                    }
                    else -> {
                        val ai = try {
                            pm.resolveActivity(candidate, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
                        } catch (_: Exception) {
                            null
                        }
                        if (ai != null && ai.enabled && ai.exported && ai.permission.isNullOrEmpty()) {
                            return candidate
                        }
                    }
                }
            }
            return null
        }

        private fun componentIntent(pkg: String, cls: String): () -> Intent = {
            Intent().setComponent(ComponentName(pkg, cls))
        }

        private fun actionIntent(action: String): () -> Intent = {
            Intent(action)
        }

        private fun actionInPackageIntent(action: String, pkg: String): () -> Intent = {
            Intent(action).setPackage(pkg)
        }

        private fun packageLaunchIntent(pm: PackageManager, pkg: String): () -> Intent = {
            pm.getLaunchIntentForPackage(pkg) ?: Intent().setPackage(pkg)
        }

        @SuppressLint("InlinedApi")
        private fun buildBrandSpecificSettings(pm: PackageManager, brand: DeviceBrand): List<SettingSpec> {
            return when (brand) {
                DeviceBrand.SAMSUNG -> listOf(
                    SettingSpec(
                        titleZh = "电池",
                        titleEn = "Battery",
                        aliases = listOf("dc", "dl", "battery"),
                        intentCandidates = listOf(
                            actionIntent("com.samsung.android.sm.ACTION_BATTERY"),
                            componentIntent("com.samsung.android.sm_cn", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                            componentIntent("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
                            componentIntent("com.android.settings", "com.android.settings.Settings\$PowerUsageSummaryActivity"),
                            actionIntent(Intent.ACTION_POWER_USAGE_SUMMARY)
                        )
                    ),
                    SettingSpec(
                        titleZh = "设备维护 / 智能管理器",
                        titleEn = "Device Care",
                        aliases = listOf("sbwh", "znglq"),
                        intentCandidates = listOf(
                            actionIntent("com.samsung.android.sm.ACTION_DASHBOARD"),
                            packageLaunchIntent(pm, "com.samsung.android.sm_cn"),
                            packageLaunchIntent(pm, "com.samsung.android.lool")
                        )
                    ),
                    SettingSpec(
                        titleZh = "模式与日常程序",
                        titleEn = "Modes and Routines",
                        aliases = listOf("routines", "bixby"),
                        intentCandidates = listOf(
                            actionIntent("com.samsung.android.app.routines.action.LAUNCH_ROUTINES"),
                            packageLaunchIntent(pm, "com.samsung.android.app.routines")
                        )
                    ),
                    SettingSpec(
                        titleZh = "侧屏幕面板",
                        titleEn = "Edge Panels",
                        aliases = listOf("edge"),
                        intentCandidates = listOf(
                            actionIntent("com.samsung.android.app.cocktailbarservice.settings"),
                            componentIntent(
                                "com.samsung.android.app.cocktailbarservice",
                                "com.samsung.android.app.cocktailbarservice.settings.EdgePanelsActivity"
                            )
                        )
                    ),
                    SettingSpec(
                        titleZh = "息屏显示 / AOD",
                        titleEn = "Always On Display",
                        aliases = listOf("aod"),
                        intentCandidates = listOf(
                            componentIntent(
                                "com.samsung.android.app.aodservice",
                                "com.samsung.android.app.aodservice.settings.AODSettingsMain"
                            ),
                            actionIntent("android.settings.LOCK_SCREEN_SETTINGS")
                        )
                    ),
                    SettingSpec(
                        titleZh = "护眼模式 / 舒适度保护",
                        titleEn = "Eye Comfort Shield",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            componentIntent("com.android.settings", "com.android.settings.Settings\$BlueLightFilterSettingsActivity"),
                            actionIntent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS)
                        )
                    ),
                    SettingSpec(
                        titleZh = "高级功能 / 动作与手势",
                        titleEn = "Advanced Features",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            componentIntent("com.android.settings", "com.android.settings.Settings\$UsefulFeatureMainActivity")
                        )
                    ),
                    SettingSpec(
                        titleZh = "安全文件夹",
                        titleEn = "Secure Folder",
                        aliases = listOf("knox"),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.samsung.knox.securefolder")
                        )
                    ),
                    SettingSpec(
                        titleZh = "软件更新 / 系统更新",
                        titleEn = "Software Update",
                        aliases = listOf("gx", "rjgx", "xtgx", "oneui", "update"),
                        intentCandidates = listOf(
                            componentIntent("com.android.settings", "com.android.settings.Settings\$SoftwareUpdateSettingLaunchActivity"),
                            componentIntent("com.samsung.android.settings", "com.samsung.android.settings.deviceinfo.SoftwareUpdateActivity"),
                            actionInPackageIntent("com.samsung.settings.SOFTWARE_UPDATE_SETTINGS", "com.android.settings"),
                            actionInPackageIntent("sec.fota.action.SOFTWARE_UPDATE", "com.wssyncmldm"),
                            actionInPackageIntent("sec.fota.action.SOFTWARE_UPDATE", "com.ws.dm"),
                            actionInPackageIntent("android.settings.SYSTEM_UPDATE_SETTINGS", "com.android.settings"),
                            actionIntent(Settings.ACTION_DEVICE_INFO_SETTINGS)
                        )
                    )
                )

                DeviceBrand.XIAOMI -> listOf(
                    SettingSpec(
                        titleZh = "电池",
                        titleEn = "Battery",
                        aliases = listOf("dc", "dl", "battery"),
                        intentCandidates = listOf(
                            componentIntent("com.miui.securitycenter", "com.miui.powercenter.PowerMainActivity"),
                            actionIntent(Intent.ACTION_POWER_USAGE_SUMMARY)
                        )
                    ),
                    SettingSpec(
                        titleZh = "应用双开",
                        titleEn = "Dual Apps",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            componentIntent("com.miui.securitycore", "com.miui.xspace.ui.activity.XSpaceSettingActivity")
                        )
                    ),
                    SettingSpec(
                        titleZh = "应用锁",
                        titleEn = "App Lock",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            componentIntent("com.miui.securitycenter", "com.miui.applicationlock.SettingLockActivity")
                        )
                    ),
                    SettingSpec(
                        titleZh = "自启动管理",
                        titleEn = "Autostart",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            componentIntent("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
                        )
                    ),
                    SettingSpec(
                        titleZh = "手机管家",
                        titleEn = "Security Center",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.miui.securitycenter")
                        )
                    )
                )

                DeviceBrand.OPLUS -> listOf(
                    SettingSpec(
                        titleZh = "电池",
                        titleEn = "Battery",
                        aliases = listOf("dc", "dl", "battery"),
                        intentCandidates = listOf(
                            componentIntent("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
                            packageLaunchIntent(pm, "com.oplus.battery"),
                            actionIntent(Intent.ACTION_POWER_USAGE_SUMMARY)
                        )
                    ),
                    SettingSpec(
                        titleZh = "应用分身",
                        titleEn = "App Cloner",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.oplus.multiapp"),
                            packageLaunchIntent(pm, "com.coloros.multiapp")
                        )
                    ),
                    SettingSpec(
                        titleZh = "手机管家 / 权限隐私",
                        titleEn = "Phone Manager",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.oplus.phonemanager"),
                            packageLaunchIntent(pm, "com.coloros.phonemanager")
                        )
                    )
                )

                DeviceBrand.VIVO -> listOf(
                    SettingSpec(
                        titleZh = "电池",
                        titleEn = "Battery",
                        aliases = listOf("dc", "dl", "battery"),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.iqoo.powersaving"),
                            actionIntent(Intent.ACTION_POWER_USAGE_SUMMARY)
                        )
                    ),
                    SettingSpec(
                        titleZh = "i管家",
                        titleEn = "iManager",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.iqoo.secure")
                        )
                    ),
                    SettingSpec(
                        titleZh = "应用分身",
                        titleEn = "App Clone",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.vivo.doubleinstance")
                        )
                    )
                )

                DeviceBrand.HUAWEI_HONOR -> listOf(
                    SettingSpec(
                        titleZh = "电池",
                        titleEn = "Battery",
                        aliases = listOf("dc", "dl", "battery"),
                        intentCandidates = listOf(
                            componentIntent("com.huawei.systemmanager", "com.huawei.systemmanager.power.ui.HwPowerManagerActivity"),
                            componentIntent("com.hihonor.systemmanager", "com.hihonor.systemmanager.power.ui.HwPowerManagerActivity"),
                            actionIntent(Intent.ACTION_POWER_USAGE_SUMMARY)
                        )
                    ),
                    SettingSpec(
                        titleZh = "系统管家",
                        titleEn = "Optimizer",
                        aliases = emptyList(),
                        intentCandidates = listOf(
                            packageLaunchIntent(pm, "com.huawei.systemmanager"),
                            packageLaunchIntent(pm, "com.hihonor.systemmanager")
                        )
                    )
                )

                DeviceBrand.PIXEL_AOSP -> listOf(
                    SettingSpec(
                        titleZh = "电池",
                        titleEn = "Battery",
                        aliases = listOf("dc", "dl", "battery"),
                        intentCandidates = listOf(
                            actionIntent(Intent.ACTION_POWER_USAGE_SUMMARY)
                        )
                    )
                )
            }
        }

        @SuppressLint("InlinedApi")
        private fun buildCommonSettings(brand: DeviceBrand): List<SettingSpec> {
            val list = mutableListOf(
                SettingSpec("WLAN / 无线网络", "Wi-Fi", listOf("wifi", "wlan"), listOf(actionIntent(Settings.ACTION_WIFI_SETTINGS))),
                SettingSpec("蓝牙设置", "Bluetooth", listOf("bt", "bluetooth"), listOf(actionIntent(Settings.ACTION_BLUETOOTH_SETTINGS))),
                SettingSpec("移动网络 / 蜂窝", "Mobile Network", listOf("5g", "sim"), listOf(actionIntent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS))),
                SettingSpec("数据使用 / 流量管理", "Data Usage", emptyList(), listOf(actionIntent(Settings.ACTION_DATA_USAGE_SETTINGS))),
                SettingSpec("个人热点 / 共享", "Hotspot & Tethering", listOf("hotspot"), listOf(actionIntent(Settings.ACTION_WIRELESS_SETTINGS))),
                SettingSpec("NFC / 触碰付款", "NFC", listOf("nfc"), listOf(actionIntent(Settings.ACTION_NFC_SETTINGS))),
                SettingSpec("飞行模式", "Airplane Mode", emptyList(), listOf(actionIntent(Settings.ACTION_AIRPLANE_MODE_SETTINGS))),
                SettingSpec("投屏 / 多屏互动", "Cast", emptyList(), listOf(actionIntent(Settings.ACTION_CAST_SETTINGS))),
                SettingSpec("VPN 设置", "VPN", listOf("vpn"), listOf(actionIntent(Settings.ACTION_VPN_SETTINGS))),
                SettingSpec("显示与亮度 / 屏幕", "Display", emptyList(), listOf(actionIntent(Settings.ACTION_DISPLAY_SETTINGS))),
                SettingSpec("声音与振动 / 音量", "Sound & Vibration", emptyList(), listOf(actionIntent(Settings.ACTION_SOUND_SETTINGS))),
                SettingSpec("壁纸与个性化", "Wallpaper", emptyList(), listOf(actionIntent(Intent.ACTION_SET_WALLPAPER))),
                SettingSpec("日期和时间", "Date & Time", emptyList(), listOf(actionIntent(Settings.ACTION_DATE_SETTINGS))),
                SettingSpec("语言与地区", "Language & Region", emptyList(), listOf(actionIntent(Settings.ACTION_LOCALE_SETTINGS))),
                SettingSpec("输入法与键盘", "Keyboard & Input", emptyList(), listOf(actionIntent(Settings.ACTION_INPUT_METHOD_SETTINGS))),
                SettingSpec("位置信息 / 定位", "Location", listOf("gps"), listOf(actionIntent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))),
                SettingSpec("密码与安全 / 隐私", "Security & Privacy", emptyList(), listOf(actionIntent(Settings.ACTION_SECURITY_SETTINGS))),
                SettingSpec("生物识别 / 指纹面部", "Biometrics", emptyList(), listOf(actionIntent(Settings.ACTION_BIOMETRIC_ENROLL))),
                SettingSpec("锁屏与息屏", "Lock Screen", emptyList(), listOf(actionIntent("android.settings.LOCK_SCREEN_SETTINGS"))),
                SettingSpec("应用管理 / 列表", "Apps", emptyList(), listOf(actionIntent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS))),
                SettingSpec("默认应用设置", "Default Apps", emptyList(), listOf(actionIntent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))),
                SettingSpec("通知管理 / 状态栏", "Notifications", emptyList(), listOf(actionIntent(Settings.ACTION_ALL_APPS_NOTIFICATION_SETTINGS))),
                SettingSpec("悬浮窗权限", "Display Over Other Apps", emptyList(), listOf(actionIntent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))),
                SettingSpec("未知来源安装", "Install Unknown Apps", emptyList(), listOf(actionIntent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))),
                SettingSpec("画中画权限", "Picture-in-Picture", emptyList(), listOf(actionIntent("android.settings.PICTURE_IN_PICTURE_SETTINGS"))),
                SettingSpec("后台运行 / 电池优化", "Battery Optimization", emptyList(), listOf(actionIntent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))),
                SettingSpec("存储空间 / 内存", "Storage", emptyList(), listOf(actionIntent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))),
                SettingSpec("账号与同步", "Accounts & Sync", emptyList(), listOf(actionIntent(Settings.ACTION_SYNC_SETTINGS))),
                SettingSpec("关于手机 / 设备信息", "About Phone", emptyList(), listOf(actionIntent(Settings.ACTION_DEVICE_INFO_SETTINGS))),
                SettingSpec("开发者选项", "Developer Options", emptyList(), listOf(actionIntent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS))),
                SettingSpec("省电模式", "Battery Saver", emptyList(), listOf(actionIntent(Settings.ACTION_BATTERY_SAVER_SETTINGS))),
                SettingSpec("无障碍 / 辅助功能", "Accessibility", emptyList(), listOf(actionIntent(Settings.ACTION_ACCESSIBILITY_SETTINGS))),
                SettingSpec(
                    titleZh = if (brand == DeviceBrand.SAMSUNG) "免打扰 / 勿扰模式" else "勿扰模式 / 免打扰",
                    titleEn = "Do Not Disturb",
                    aliases = listOf("mdr", "mdrms", "wrms", "dnd", "miandarao", "wurao"),
                    intentCandidates = listOf(
                        componentIntent("com.android.settings", "com.android.settings.Settings\$ZenModeSettingsActivity"),
                        componentIntent("com.android.settings", "com.android.settings.Settings\$ZenModeDNDSettingsActivity"),
                        actionIntent("android.settings.ZEN_MODE_SETTINGS"),
                        actionIntent(Settings.ACTION_ZEN_MODE_PRIORITY_SETTINGS),
                        actionIntent(Settings.ACTION_SOUND_SETTINGS)
                    )
                ),
                SettingSpec("默认桌面 / 主屏幕", "Home Screen", emptyList(), listOf(actionIntent(Settings.ACTION_HOME_SETTINGS))),
                SettingSpec("单手操作模式", "One-handed Mode", emptyList(), listOf(actionIntent("android.settings.action.ONE_HANDED_SETTINGS")))
            )

            if (brand != DeviceBrand.SAMSUNG) {
                list.add(
                    SettingSpec("深色模式 / 护眼", "Dark Mode & Night Light", emptyList(), listOf(actionIntent(Settings.ACTION_NIGHT_DISPLAY_SETTINGS)))
                )
                list.add(
                    SettingSpec("系统更新 / 软件升级", "System Update", emptyList(), listOf(actionIntent("android.settings.SYSTEM_UPDATE_SETTINGS")))
                )
            }

            return list
        }

        private fun detectIconPackPackages(pm: PackageManager): Set<String> {
            val iconPackPkgs = hashSetOf<String>()
            for (action in ICON_PACK_INTENT_ACTIONS) {
                try {
                    val matches = pm.queryIntentActivities(Intent(action), PackageManager.MATCH_ALL)
                    for (ri in matches) {
                        ri.activityInfo?.packageName?.let { iconPackPkgs.add(it) }
                    }
                } catch (_: Exception) {
                }
            }
            try {
                val mainIconPack = Intent(Intent.ACTION_MAIN).addCategory("com.anddoes.launcher.THEME")
                pm.queryIntentActivities(mainIconPack, PackageManager.MATCH_ALL).forEach {
                    it.activityInfo?.packageName?.let { pkg -> iconPackPkgs.add(pkg) }
                }
            } catch (_: Exception) {
            }
            return iconPackPkgs
        }

        private fun isIconPackHeuristic(packageName: String, appName: String): Boolean {
            val pkg = packageName.lowercase(Locale.ROOT)
            val name = appName.lowercase(Locale.ROOT)
            if (pkg.contains("launcher") && !pkg.contains("iconpack") && !name.contains("图标包") && !name.contains("icon pack")) {
                return false
            }
            return name.contains("图标包") ||
                name.contains("icon pack") ||
                name.contains("iconpack") ||
                pkg.contains("iconpack") ||
                pkg.contains("icon_pack")
        }

        private fun normalizePhoneNumber(number: String): String {
            val sb = StringBuilder()
            for (c in number) {
                if (c.isDigit() || (c == '+' && sb.isEmpty())) sb.append(c)
            }
            return sb.toString()
        }

        private fun formatPhoneTypeLabel(
            context: Context,
            phoneType: Int,
            customLabel: String?,
            isChinese: Boolean
        ): String {
            if (isChinese) {
                return when (phoneType) {
                    ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "家庭"
                    ContactsContract.CommonDataKinds.Phone.TYPE_WORK,
                    ContactsContract.CommonDataKinds.Phone.TYPE_WORK_MOBILE,
                    ContactsContract.CommonDataKinds.Phone.TYPE_COMPANY_MAIN -> "公司"
                    ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "手机"
                    ContactsContract.CommonDataKinds.Phone.TYPE_MAIN -> "主要"
                    ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM ->
                        customLabel?.trim()?.takeIf { it.isNotEmpty() } ?: "其他"
                    else -> ContactsContract.CommonDataKinds.Phone
                        .getTypeLabel(context.resources, phoneType, customLabel)
                        .toString()
                        .ifBlank { "其他" }
                }
            }
            return ContactsContract.CommonDataKinds.Phone
                .getTypeLabel(context.resources, phoneType, customLabel)
                .toString()
                .ifBlank { "Other" }
        }
    }
}
