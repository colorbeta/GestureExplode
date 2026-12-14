package com.gesture.explode.ui.search

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.gesture.explode.data.AppShortcutItem
import com.gesture.explode.data.CatalogRepository
import com.gesture.explode.data.PreferencesRepository
import com.gesture.explode.data.SearchItem
import com.gesture.explode.data.SearchItemType
import com.gesture.explode.data.ShortcutResolver
import com.gesture.explode.data.UserPreferences
import com.gesture.explode.data.detectDeviceBrand
import com.gesture.explode.domain.InkEngineMode
import com.gesture.explode.domain.MlKitBridgeProvider
import com.gesture.explode.domain.MlKitModelState
import com.gesture.explode.domain.OfflineInkRecognizer
import com.gesture.explode.domain.RecognitionDecision
import com.gesture.explode.domain.SearchEngine
import com.gesture.explode.domain.StrokePoint
import com.gesture.explode.ui.components.AppIconCache
import com.gesture.explode.ui.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

class SearchViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val prefsRepo = PreferencesRepository(appContext)
    private val catalogRepo = CatalogRepository(appContext)
    private val mlKitBridge = MlKitBridgeProvider.create(appContext)
    private val deviceBrand = detectDeviceBrand()
    private var isChinese: Boolean = Locale.getDefault().language == "zh"

    @Volatile
    private var recognizer: OfflineInkRecognizer? = null

    private var appCallbackHandle: AutoCloseable? = null
    private var contactsObserverHandle: AutoCloseable? = null
    private var appReloadJob: Job? = null
    private var contactsReloadJob: Job? = null

    val preferences: StateFlow<UserPreferences> = prefsRepo.preferences
    val mlKitSupported: Boolean = mlKitBridge.isSupported
    val mlKitState: StateFlow<MlKitModelState> = mlKitBridge.state
    val mlKitError: StateFlow<String?> = mlKitBridge.errorMessage

    private val _isModelReady = MutableStateFlow(false)
    val isModelReady: StateFlow<Boolean> = _isModelReady.asStateFlow()

    private val _hasContactPermission = MutableStateFlow(checkContactPermission())
    val hasContactPermission: StateFlow<Boolean> = _hasContactPermission.asStateFlow()

    private val _hasShortcutHostPermission = MutableStateFlow(checkShortcutHostPermission())
    val hasShortcutHostPermission: StateFlow<Boolean> = _hasShortcutHostPermission.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _lastCandidates = MutableStateFlow<List<String>>(emptyList())
    val lastCandidates: StateFlow<List<String>> = _lastCandidates.asStateFlow()

    private val _activeShortcuts = MutableStateFlow<Pair<SearchItem, List<AppShortcutItem>>?>(null)
    val activeShortcuts: StateFlow<Pair<SearchItem, List<AppShortcutItem>>?> = _activeShortcuts.asStateFlow()

    private val _allApps = MutableStateFlow<List<SearchItem>>(emptyList())
    private val _allContacts = MutableStateFlow<List<SearchItem>>(emptyList())
    private val _allSystemSettings = MutableStateFlow<List<SearchItem>>(emptyList())

    val allItems: StateFlow<List<SearchItem>> = combine(
        _allApps,
        _allContacts,
        _allSystemSettings,
        preferences
    ) { apps, contacts, sysSettings, prefs ->
        val list = ArrayList<SearchItem>(apps.size + contacts.size + sysSettings.size)
        if (prefs.searchAppsEnabled) {
            for (item in apps) if (item.type == SearchItemType.APP) list.add(item)
        }
        if (prefs.searchIconPacksEnabled) {
            for (item in apps) if (item.type == SearchItemType.ICON_PACK) list.add(item)
        }
        if (prefs.searchSettingsEnabled) {
            for (item in apps) if (item.type == SearchItemType.SETTINGS) list.add(item)
            list.addAll(sysSettings)
        }
        if (prefs.searchContactsEnabled) {
            list.addAll(contacts)
        }
        list.sortBy { it.titleLower }
        list
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val filteredItems: StateFlow<List<SearchItem>> = combine(
        _searchQuery,
        allItems,
        prefsRepo.usageMap,
        preferences
    ) { query, items, usage, prefs ->
        SearchEngine.filterAndRank(
            query = query,
            allItems = items,
            usageMap = usage,
            smartRankingEnabled = prefs.smartRankingEnabled
        )
    }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch(Dispatchers.Default) {
            val loaded = appContext.assets.open("emnist_cnn.bin").use { cnnIn ->
                appContext.assets.open("stroke_transformer_alnum.bin").use { trIn ->
                    OfflineInkRecognizer.load(cnnIn, trIn)
                }
            }
            recognizer = loaded
            _isModelReady.value = true
        }

        if (mlKitBridge.isSupported) {
            viewModelScope.launch(Dispatchers.IO) {
                mlKitBridge.checkLocalModelStatus()
                if (preferences.value.inkEngineMode == InkEngineMode.MLKIT_ENHANCED &&
                    mlKitBridge.state.value != MlKitModelState.READY_OFFLINE
                ) {
                    prefsRepo.setInkEngineMode(InkEngineMode.BUILTIN_DUAL)
                }
            }
        }

        reloadAppsAndSettings()

        appCallbackHandle = catalogRepo.registerAppChangesCallback {
            appReloadJob?.cancel()
            appReloadJob = viewModelScope.launch {
                delay(250L)
                reloadAppsAndSettings()
            }
        }

        if (preferences.value.searchContactsEnabled && _hasContactPermission.value) {
            reloadContacts()
            registerContactsObserverIfNeeded()
        }
    }

    override fun onCleared() {
        super.onCleared()
        appCallbackHandle?.close()
        contactsObserverHandle?.close()
        mlKitBridge.close()
    }

    fun onResumeResetAndRefresh() {
        clearSearch()
        val currentLangIsZh = Locale.getDefault().language == "zh"
        if (currentLangIsZh != isChinese) {
            isChinese = currentLangIsZh
            reloadAppsAndSettings()
            if (preferences.value.searchContactsEnabled && _hasContactPermission.value) {
                reloadContacts()
            }
        }
        refreshPermissionState()
    }

    fun refreshPermissionState() {
        val granted = checkContactPermission()
        val prev = _hasContactPermission.value
        _hasContactPermission.value = granted
        if (granted && preferences.value.searchContactsEnabled) {
            if (!prev || contactsObserverHandle == null) {
                reloadContacts()
                registerContactsObserverIfNeeded()
            }
        } else if (!granted && prev || !preferences.value.searchContactsEnabled) {
            _allContacts.value = emptyList()
            contactsObserverHandle?.close()
            contactsObserverHandle = null
        }

        val hostGranted = checkShortcutHostPermission()
        if (hostGranted != _hasShortcutHostPermission.value) {
            _hasShortcutHostPermission.value = hostGranted
            reloadAppsAndSettings()
        }
    }

    fun onContactPermissionResult(granted: Boolean) {
        _hasContactPermission.value = granted
        if (granted && preferences.value.searchContactsEnabled) {
            reloadContacts()
            registerContactsObserverIfNeeded()
        } else {
            _allContacts.value = emptyList()
            contactsObserverHandle?.close()
            contactsObserverHandle = null
        }
    }

    private fun checkContactPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            appContext,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun checkShortcutHostPermission(): Boolean {
        val la = appContext.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
        return try {
            la?.hasShortcutHostPermission() == true
        } catch (_: Exception) {
            false
        }
    }

    private fun registerContactsObserverIfNeeded() {
        if (contactsObserverHandle != null) return
        contactsObserverHandle = catalogRepo.registerContactsObserver {
            contactsReloadJob?.cancel()
            contactsReloadJob = viewModelScope.launch {
                delay(300L)
                reloadContacts()
            }
        }
    }

    private fun reloadAppsAndSettings() {
        ShortcutResolver.clearCache()
        viewModelScope.launch(Dispatchers.IO) {
            val loadedApps = catalogRepo.loadInstalledApps(isChinese)
            val loadedSettings = catalogRepo.loadSystemSettingsItems(isChinese, deviceBrand)
            _allApps.value = loadedApps
            _allSystemSettings.value = loadedSettings

            val iconSizePx = (42f * appContext.resources.displayMetrics.density)
                .roundToInt()
                .coerceIn(108, 224)
            AppIconCache.preload(
                context = appContext,
                items = loadedApps.filter { it.type == SearchItemType.APP || it.type == SearchItemType.ICON_PACK },
                targetSizePx = iconSizePx
            )
        }
    }

    private fun reloadContacts() {
        viewModelScope.launch(Dispatchers.IO) {
            _allContacts.value = catalogRepo.loadContacts(isChinese)
        }
    }

    fun recognizeInk(
        strokes: List<List<StrokePoint>>,
        onAccepted: () -> Unit
    ) {
        val rec = recognizer ?: return
        viewModelScope.launch(Dispatchers.Default) {
            val useMlKit = mlKitBridge.isSupported &&
                preferences.value.inkEngineMode == InkEngineMode.MLKIT_ENHANCED &&
                mlKitBridge.state.value == MlKitModelState.READY_OFFLINE

            val rawCandidates = if (useMlKit) {
                mlKitBridge.recognizeAlphanumeric(strokes, maxCandidates = 10)
                    .ifEmpty { rec.recognize(strokes, maxCandidates = 10) }
            } else {
                rec.recognize(strokes, maxCandidates = 10)
            }
            if (rawCandidates.isEmpty()) return@launch
            val decision = SearchEngine.resolveRecognitionChoice(
                rawCandidates = rawCandidates,
                baseQuery = _searchQuery.value,
                filteredItems = filteredItems.value,
                allItems = allItems.value
            ) ?: return@launch

            withContext(Dispatchers.Main) {
                _searchQuery.value = decision.updatedQuery
                _lastCandidates.value = decision.candidates
                onAccepted()
            }
        }
    }

    fun selectCandidate(replacement: String) {
        val query = _searchQuery.value
        if (query.isEmpty()) return
        val previousChar = query.last().toString()
        val newPrefix = query.dropLast(1)
        val all = allItems.value
        val updatedQuery = SearchEngine.tryPromotePrefixToDigits(newPrefix, replacement, all)
        _searchQuery.value = updatedQuery
        val altPrefix = updatedQuery.dropLast(1)
        _lastCandidates.value = (listOf(previousChar) + _lastCandidates.value.filter { it != replacement })
            .distinct()
            .sortedByDescending { alt ->
                if (alt == previousChar) 2
                else if (SearchEngine.matchesAnyItem(all, altPrefix + alt)) 1
                else 0
            }
            .take(4)
    }

    fun backspace() {
        val q = _searchQuery.value
        if (q.isNotEmpty()) {
            _searchQuery.value = q.dropLast(1)
            _lastCandidates.value = emptyList()
        }
    }

    fun clearSearch() {
        _searchQuery.value = ""
        _lastCandidates.value = emptyList()
        _activeShortcuts.value = null
    }

    fun dismissShortcutsMenu() {
        _activeShortcuts.value = null
    }

    fun openShortcutsMenu(item: SearchItem) {
        if (item.shortcuts.isNotEmpty()) {
            _activeShortcuts.value = item to item.shortcuts
        }
    }

    fun launchShortcut(context: Context, parentItem: SearchItem, shortcut: AppShortcutItem): Boolean {
        return try {
            if (shortcut.launcherShortcutId != null) {
                val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                val userHandle = catalogRepo.resolveUserHandle(shortcut.userSerialNumber)
                if (la != null && userHandle != null && la.hasShortcutHostPermission()) {
                    la.startShortcut(parentItem.launchData, shortcut.launcherShortcutId, null, null, userHandle)
                    prefsRepo.recordLaunch(parentItem.uniqueKey)
                    clearSearch()
                    return true
                }
            }
            val intent = Intent(shortcut.intent).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            prefsRepo.recordLaunch(parentItem.uniqueKey)
            clearSearch()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun launchItem(context: Context, item: SearchItem): Boolean {
        try {
            if ((item.type == SearchItemType.APP || item.type == SearchItemType.ICON_PACK || item.type == SearchItemType.SETTINGS) &&
                item.componentName != null
            ) {
                val la = context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
                val userHandle = catalogRepo.resolveUserHandle(item.userSerialNumber)
                if (la != null && userHandle != null) {
                    la.startMainActivity(item.componentName, userHandle, null, null)
                    prefsRepo.recordLaunch(item.uniqueKey)
                    clearSearch()
                    return true
                }
            }

            val intent = when (item.type) {
                SearchItemType.APP, SearchItemType.ICON_PACK ->
                    context.packageManager.getLaunchIntentForPackage(item.launchData)
                SearchItemType.SETTINGS ->
                    context.packageManager.getLaunchIntentForPackage(item.launchData)
                        ?: Intent(Settings.ACTION_SETTINGS)
                SearchItemType.SYSTEM_ACTION ->
                    item.resolvedIntent?.let { Intent(it) } ?: Intent(item.launchData)
                SearchItemType.CONTACT ->
                    Intent(Intent.ACTION_VIEW).apply {
                        data = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_URI, item.contactId)
                    }
            }
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                prefsRepo.recordLaunch(item.uniqueKey)
                clearSearch()
                return true
            }
        } catch (_: Exception) {
            if (item.type == SearchItemType.SYSTEM_ACTION) {
                try {
                    val fallback = if (item.aliases.contains("dc")) {
                        Intent(Intent.ACTION_POWER_USAGE_SUMMARY)
                    } else {
                        Intent(Settings.ACTION_SETTINGS)
                    }
                    fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(fallback)
                    prefsRepo.recordLaunch(item.uniqueKey)
                    clearSearch()
                    return true
                } catch (_: Exception) {
                }
            }
        }
        return false
    }

    fun dialContact(context: Context, item: SearchItem): Boolean {
        val phone = item.phoneNumber ?: item.launchData
        if (phone.isBlank()) return false
        return try {
            val dialIntent = Intent(Intent.ACTION_DIAL, Uri.parse("tel:${Uri.encode(phone)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(dialIntent)
            prefsRepo.recordLaunch(item.uniqueKey)
            clearSearch()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun smsContact(context: Context, item: SearchItem): Boolean {
        val phone = item.phoneNumber ?: item.launchData
        if (phone.isBlank()) return false
        return try {
            val smsIntent = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${Uri.encode(phone)}")).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(smsIntent)
            prefsRepo.recordLaunch(item.uniqueKey)
            clearSearch()
            true
        } catch (_: Exception) {
            false
        }
    }

    fun setThemeMode(mode: ThemeMode) = prefsRepo.setThemeMode(mode)
    fun setDynamicColor(enabled: Boolean) = prefsRepo.setDynamicColor(enabled)
    fun setHapticsEnabled(enabled: Boolean) = prefsRepo.setHapticsEnabled(enabled)
    fun setHapticStrength(strength: Float) = prefsRepo.setHapticStrength(strength)
    fun setSearchApps(enabled: Boolean) = prefsRepo.setSearchApps(enabled)
    fun setSearchContacts(enabled: Boolean) {
        prefsRepo.setSearchContacts(enabled)
        if (enabled && _hasContactPermission.value) {
            reloadContacts()
            registerContactsObserverIfNeeded()
        } else if (!enabled) {
            _allContacts.value = emptyList()
            contactsObserverHandle?.close()
            contactsObserverHandle = null
        }
    }
    fun setSearchSettings(enabled: Boolean) = prefsRepo.setSearchSettings(enabled)
    fun setSearchIconPacks(enabled: Boolean) = prefsRepo.setSearchIconPacks(enabled)
    fun setSmartRanking(enabled: Boolean) = prefsRepo.setSmartRanking(enabled)
    fun setWritingSpeedDelay(delayMs: Long) = prefsRepo.setWritingSpeedDelay(delayMs)

    fun setInkEngineMode(mode: InkEngineMode) {
        if (mode == InkEngineMode.MLKIT_ENHANCED && mlKitBridge.state.value != MlKitModelState.READY_OFFLINE) {
            return
        }
        prefsRepo.setInkEngineMode(mode)
    }

    fun downloadMlKitModelOnce() {
        if (!mlKitBridge.isSupported) return
        mlKitBridge.downloadModelOnce {
            prefsRepo.setInkEngineMode(InkEngineMode.MLKIT_ENHANCED)
        }
    }

    fun deleteMlKitModel() {
        if (!mlKitBridge.isSupported) return
        prefsRepo.setInkEngineMode(InkEngineMode.BUILTIN_DUAL)
        mlKitBridge.deleteDownloadedModel()
    }
}
