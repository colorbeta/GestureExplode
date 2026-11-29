package com.gesture.explode.data

import android.content.ComponentName
import android.content.Intent
import android.content.pm.ShortcutInfo
import androidx.compose.runtime.Immutable

enum class SearchItemType { APP, ICON_PACK, CONTACT, SETTINGS, SYSTEM_ACTION }

enum class DeviceBrand(val displayNameZh: String, val displayNameEn: String) {
    SAMSUNG("Samsung One UI", "Samsung One UI"),
    XIAOMI("小米 HyperOS / MIUI", "Xiaomi HyperOS / MIUI"),
    OPLUS("OPPO / 一加 / 真我 ColorOS", "OPPO / OnePlus / Realme"),
    VIVO("vivo / iQOO OriginOS", "vivo / iQOO OriginOS"),
    HUAWEI_HONOR("华为 / 荣耀", "Huawei / Honor"),
    PIXEL_AOSP("Android 原生", "Stock Android")
}

@Immutable
data class AppShortcutItem(
    val id: String,
    val label: String,
    val intent: Intent,
    val iconPackageName: String? = null,
    val iconResId: Int = 0,
    val launcherShortcutId: String? = null,
    val userSerialNumber: Long = 0L,
    val shortcutInfo: ShortcutInfo? = null
)

data class UsageRecord(
    val count: Int,
    val lastUsedMs: Long
)

@Immutable
data class SearchItem(
    val title: String,
    val subtitle: String,
    val pinyinIndex: PinyinIndex,
    val launchData: String,
    val type: SearchItemType,
    val contactId: String? = null,
    val aliases: List<String> = emptyList(),
    val resolvedIntent: Intent? = null,
    val componentName: ComponentName? = null,
    val userSerialNumber: Long = 0L,
    val isSecondaryProfile: Boolean = false,
    val shortcuts: List<AppShortcutItem> = emptyList(),
    val photoUri: String? = null,
    val phoneNumber: String? = null,
    val titleLower: String = title.lowercase(),
    val subtitleLower: String = subtitle.lowercase(),
    val normalizedPhone: String = if (type == SearchItemType.CONTACT) normalizeDigitsOnly(subtitle) else "",
    val uniqueKey: String = buildUniqueKey(type, launchData, componentName, userSerialNumber, contactId, title)
) {
    val initials: String get() = pinyinIndex.primaryInitials
    val initialIndices: IntArray get() = pinyinIndex.initialPositions

    companion object {
        fun normalizeDigitsOnly(raw: String): String {
            val sb = StringBuilder(raw.length)
            for (c in raw) {
                if (c.isDigit()) sb.append(c)
            }
            return sb.toString()
        }

        private fun buildUniqueKey(
            type: SearchItemType,
            launchData: String,
            componentName: ComponentName?,
            userSerialNumber: Long,
            contactId: String?,
            title: String
        ): String = when (type) {
            SearchItemType.CONTACT -> "CONTACT_${contactId.orEmpty()}_$launchData"
            SearchItemType.SYSTEM_ACTION -> "SYS_${launchData}_$title"
            else -> "${type.name}_${componentName?.flattenToShortString() ?: launchData}_u$userSerialNumber"
        }
    }
}
