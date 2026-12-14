package com.cr.tunnel.ui.main

import android.app.Application
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.cr.tunnel.AppConfig
import com.cr.tunnel.R
import com.cr.tunnel.core.BlockPageDetector
import com.cr.tunnel.dto.CheckUpdateResult
import com.cr.tunnel.dto.GroupMapItem
import com.cr.tunnel.dto.LocateTarget
import com.cr.tunnel.dto.TestServiceMessage
import com.cr.tunnel.dto.entities.ProfileItem
import com.cr.tunnel.dto.entities.ServersCache
import com.cr.tunnel.dto.entities.SubscriptionCache
import com.cr.tunnel.extension.isComplexType
import com.cr.tunnel.extension.matchesPattern
import com.cr.tunnel.extension.moveItem
import com.cr.tunnel.handler.AngConfigManager
import com.cr.tunnel.handler.LatencyHistoryManager
import com.cr.tunnel.handler.MmkvManager
import com.cr.tunnel.handler.NetModVault
import com.cr.tunnel.handler.NpvsPasswordException
import com.cr.tunnel.handler.NpvsVault
import com.cr.tunnel.handler.UpdateCheckerManager
import com.cr.tunnel.ui.base.BaseViewModel
import com.cr.tunnel.util.LogUtil
import com.cr.tunnel.util.WarpRegistrar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.regex.PatternSyntaxException

class MainViewModel(
    application: Application,
    private val dataSource: MainDataSource
) : BaseViewModel(application) {

    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
    private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default
    private val preloadDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val disconnectedText: String = dataSource.getString(R.string.connection_not_connected)
    private val connectedText: String = dataSource.getString(R.string.connection_connected)

    private val CONNECT_WATCHDOG_MS = 25_000L
    private val BLOCK_PAGE_CHECK_MS = 120_000L
    private var connectWatchdogJob: Job? = null
    private var fallbackJob: Job? = null
    private var blockPageJob: Job? = null
    private var fallbackAttempts = 0
    private var blockPageWarned = false

    private var trafficPollJob: Job? = null
    private var lastTrafficQueryTime = 0L
    private var prevTrafficUplink = 0L
    private var prevTrafficDownlink = 0L
    private var hasPrevTraffic = false

    private var autoOptimizePending = false
    private var autoConnectBestServers = false
    private val _autoConnectRequest = MutableStateFlow(0L)
    val autoConnectRequest: StateFlow<Long> = _autoConnectRequest.asStateFlow()

    private val _updatePrompt = MutableStateFlow<CheckUpdateResult?>(null)
    val updatePrompt: StateFlow<CheckUpdateResult?> = _updatePrompt.asStateFlow()

    // ---------- UI state ----------
    private val _uiState = MutableStateFlow(
        MainUiState(
            selectedGroupId = dataSource.getSelectedSubscriptionId(),
            selectedGuid = dataSource.getSelectServer(),
            statusText = disconnectedText,
            confirmRemove = dataSource.getConfirmRemove(),
            doubleColumnDisplay = dataSource.getDoubleColumnDisplay()
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    private val _trafficState = MutableStateFlow(TrafficUiState())
    val trafficState: StateFlow<TrafficUiState> = _trafficState.asStateFlow()

    // ---------- Keyword filtering ----------
    @Volatile
    private var keywordFilter: String = ""
    private var filterJob: Job? = null

    // ---------- Groups & cache ----------
    private val cacheMutex = Mutex()
    private val groupDataCache = mutableMapOf<String, List<ServersCache>>()
    private val groupPageFlows = ConcurrentHashMap<String, MutableStateFlow<List<ServersCache>>>()
    private val groupLoadMutexes = ConcurrentHashMap<String, Mutex>()
    private val serverOrderPersistenceJobs = mutableMapOf<String, Job>()

    private var setupGroupJob: Job? = null
    private var preloadJob: Job? = null
    private var selectedGroupLoadJob: Job? = null
    private var reloadJob: Job? = null

    @Volatile
    private var testingGroupId: String? = null

    private val initialPageReady = CompletableDeferred<Unit>()

    // ---------- Service events ----------
init {
        collectServiceEvents()
        setupGroupTab()
        autoCheckForUpdate()
    }

    private fun autoCheckForUpdate() {
        viewModelScope.launch(ioDispatcher) {
            runCatching {
                val includePreRelease =
                    MmkvManager.decodeSettingsBool(AppConfig.PREF_CHECK_UPDATE_PRE_RELEASE, false)
                UpdateCheckerManager.checkForUpdate(includePreRelease)
            }.onSuccess { result ->
                if (result.hasUpdate) _updatePrompt.value = result
            }.onFailure {
                LogUtil.e(AppConfig.TAG, "Auto update check failed: ${it.message}")
            }
        }
    }

    fun dismissUpdatePrompt() {
        _updatePrompt.value = null
    }

    private fun collectServiceEvents() {
        viewModelScope.launch {
            dataSource.mainServiceEvent.collect { event ->
                handleServiceEvent(event)
            }
        }
    }

    private fun handleServiceEvent(event: MainServiceEvent) {
        when (event) {
            MainServiceEvent.StateRunning -> updateRunningState(true, clearTestingText = false)
            MainServiceEvent.StateNotRunning -> updateRunningState(false, clearTestingText = false)
            MainServiceEvent.StateStartSuccess -> {
                toastSuccess(R.string.toast_services_success)
                updateRunningState(true)
            }

            is MainServiceEvent.StateStartFailure -> {
                val error = event.errorMessage
                if (error.isNotBlank()) {
                    if (error.contains("without TLS", ignoreCase = true) ||
                        error.contains("prohibited", ignoreCase = true)
                    ) {
                        toastError(R.string.toast_vless_security_required)
                    } else {
                        toastError(error)
                    }
                } else {
                    toastError(R.string.toast_services_failure)
                }
                updateRunningState(false)
                maybeAutoFallback()
            }

            MainServiceEvent.StateStopSuccess -> updateRunningState(false)
            is MainServiceEvent.MeasureDelaySuccess -> {
                _uiState.update { it.copy(statusText = event.content) }
                // Record latency history
                val selectedGuid = uiState.value.selectedGuid
                if (selectedGuid != null) {
                    val latencyMs = parseLatencyFromContent(event.content)
                    if (latencyMs > 0) {
                        LatencyHistoryManager.addLatencyPoint(selectedGuid, latencyMs)
                    }
                }
            }

            MainServiceEvent.MeasureConfigSuccess -> {
                viewModelScope.launch(ioDispatcher) {
                    val gid = testingGroupId ?: uiState.value.selectedGroupId
                    cacheMutex.withLock { groupDataCache.remove(gid) }
                    updateGroupUi(gid, loadGroup(gid, forceRefresh = true))
                }
            }

            is MainServiceEvent.MeasureConfigNotify -> {
                _uiState.update {
                    it.copy(
                        statusText = dataSource.getString(
                            R.string.connection_running_task_left,
                            event.progress
                        )
                    )
                }
            }

            is MainServiceEvent.MeasureConfigFinish -> {
                onTestsFinished()
            }

            is MainServiceEvent.TrafficStats -> {
                val now = System.currentTimeMillis()
                val elapsedSec = ((now - lastTrafficQueryTime).coerceAtLeast(1L)) / 1000.0
                lastTrafficQueryTime = now
                // Absolute session totals; speed is the delta between updates.
                val upDelta = if (hasPrevTraffic) (event.uplink - prevTrafficUplink).takeIf { it > 0 } ?: 0L else 0L
                val downDelta = if (hasPrevTraffic) (event.downlink - prevTrafficDownlink).takeIf { it > 0 } ?: 0L else 0L
                prevTrafficUplink = event.uplink
                prevTrafficDownlink = event.downlink
                hasPrevTraffic = true
                _trafficState.update { state ->
                    state.copy(
                        uplinkSpeed = formatSpeed((upDelta / elapsedSec).toLong()),
                        downlinkSpeed = formatSpeed((downDelta / elapsedSec).toLong()),
                        totalUplink = formatBytes(event.uplink),
                        totalDownlink = formatBytes(event.downlink)
                    )
                }
            }
        }
    }

    // ---------- Public state accessors ----------
    fun serversForGroup(groupId: String): StateFlow<List<ServersCache>> =
        groupPageFlows.computeIfAbsent(groupId) { MutableStateFlow(emptyList()) }
            .asStateFlow()

    private fun mutableServersForGroup(groupId: String): MutableStateFlow<List<ServersCache>> =
        groupPageFlows.computeIfAbsent(groupId) { MutableStateFlow(emptyList()) }

    private fun currentServers(): List<ServersCache> =
        mutableServersForGroup(uiState.value.selectedGroupId).value

    // ---------- Action handler ----------
    fun onAction(action: MainAction) {
        when (action) {
            MainAction.Initialize -> initialize()
            MainAction.RefreshGroups -> setupGroupTab(forceRefresh = true)
            MainAction.TestAllServers -> testAllRealPing(true)
            MainAction.TestRealAllServers -> testAllRealPing()
            MainAction.CancelTesting -> cancelAllPing()
            MainAction.AutoOptimize -> startAutoOptimize()
            MainAction.CancelAutoOptimize -> cancelAutoOptimize()
            MainAction.RemoveAllServers -> removeAllServerAsync()
            MainAction.RemoveDuplicateServers -> removeDuplicateServerAsync()
            MainAction.RemoveInvalidServers -> removeInvalidServerAsync()
            MainAction.SortByTestResults -> sortByTestResultsAsync()
            MainAction.UpdateSubscriptions -> importConfigViaSub()
            MainAction.ExportAll -> exportAllAsync()
            is MainAction.SelectGroup -> subscriptionIdChanged(action.groupId)
            is MainAction.SelectServer -> updateSelectedGuid(action.guid)
            is MainAction.RemoveServer -> removeServerAndRefresh(action.guid)
            is MainAction.Search -> filterConfig(action.query)
            is MainAction.ImportBatchConfig -> importBatchConfig(action.configText)
            is MainAction.ImportBatchBytes -> importBatchBytes(action.bytes, action.password)
            is MainAction.RegisterWarp -> registerWarp(action.masque)
            is MainAction.LocateHandled -> consumeLocateTarget(action.target)
            is MainAction.ShareQRCode -> {
                val bitmap = dataSource.share2QRCode(action.guid)
                _uiState.update { it.copy(shareQRCodeBitmap = bitmap) }
            }

            MainAction.DismissQRCodeDialog -> {
                _uiState.update { it.copy(shareQRCodeBitmap = null) }
            }

            MainAction.ToggleService,
            MainAction.TestCurrentServer,
            MainAction.ImportQRcode,
            MainAction.ImportClipboard,
            MainAction.ImportConfigLocal,
            MainAction.ImportAether,
            is MainAction.ImportManually,
            MainAction.RestartService,
            MainAction.LocateSelectedServer,
            is MainAction.EditServer,
            is MainAction.ShareClipboard,
            is MainAction.ShareFullContent,
            is MainAction.ExportCrtFile,
            is MainAction.ExportWireguardFile,
            is MainAction.ShowLatencyGraph -> {
                // Handled by Activity via its onAction lambda
            }
        }
    }

    // ---------- Initialization ----------
    fun initialize() {
        viewModelScope.launch(preloadDispatcher) {
            try {
                initialPageReady.await()
                delay(4000L)
                dataSource.initAssets()
                dataSource.syncSubscriptions()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Main background initialization failed", error)
            }
        }
    }

    fun refreshUiSettings() {
        _uiState.update {
            it.copy(
                confirmRemove = dataSource.getConfirmRemove(),
                doubleColumnDisplay = dataSource.getDoubleColumnDisplay()
            )
        }
    }

    // ---------- Group & server loading ----------
    private suspend fun buildServersCache(guids: List<String>): List<ServersCache> =
        guids.mapNotNull { guid ->
            currentCoroutineContext().ensureActive()
            val profile = dataSource.decodeServerConfig(guid) ?: return@mapNotNull null
            val affiliation = dataSource.decodeAffiliationInfo(guid)
            ServersCache(
                guid = guid,
                profile = profile.copy(),
                testDelayMillis = affiliation?.testDelayMillis ?: 0L,
                testDelayString = affiliation?.getTestDelayString().orEmpty()
            )
        }

    private suspend fun loadGroup(
        groupId: String,
        forceRefresh: Boolean = false
    ): List<ServersCache> {
        val loadMutex = groupLoadMutexes.computeIfAbsent(groupId) { Mutex() }
        return loadMutex.withLock {
            if (!forceRefresh) {
                cacheMutex.withLock { groupDataCache[groupId]?.let { return@withLock it } }
            }
            val servers = buildServersCache(dataSource.getServerGuidList(groupId))
            currentCoroutineContext().ensureActive()
            cacheMutex.withLock { groupDataCache[groupId] = servers }
            servers
        }
    }

    private fun applyKeywordFilter(servers: List<ServersCache>): List<ServersCache> {
        val keyword = keywordFilter.trim()
        if (keyword.isEmpty()) return servers
        val regex = try {
            Regex(keyword, RegexOption.IGNORE_CASE)
        } catch (_: PatternSyntaxException) {
            return servers
        }
        return servers.filter { cache ->
            val profile = cache.profile
            profile.remarks.matchesPattern(regex, keyword) ||
                    profile.description.orEmpty().matchesPattern(regex, keyword) ||
                    profile.server.orEmpty().matchesPattern(regex, keyword) ||
                    profile.configType.name.matchesPattern(regex, keyword)
        }
    }

    private fun updateGroupUi(groupId: String, servers: List<ServersCache>) {
        mutableServersForGroup(groupId).value = applyKeywordFilter(servers)
    }

    fun getSubscriptions(): List<SubscriptionCache> = dataSource.getSubscriptions()

    private fun resolveSelectedGroup(groups: List<GroupMapItem>): String {
        val current = uiState.value.selectedGroupId
        val resolved = when {
            groups.isEmpty() -> ""
            groups.any { it.id == current } -> current
            else -> groups.first().id
        }
        if (resolved != current) {
            dataSource.setSelectedSubscriptionId(resolved)
        }
        return resolved
    }

    private fun radialPreloadOrder(groups: List<GroupMapItem>, selectedIndex: Int): List<String> {
        if (groups.isEmpty()) return emptyList()
        val result = ArrayList<String>((groups.size - 1).coerceAtLeast(0))
        for (distance in 1 until groups.size) {
            val right = selectedIndex + distance
            val left = selectedIndex - distance
            if (right in groups.indices) result += groups[right].id
            if (left in groups.indices) result += groups[left].id
        }
        return result
    }

    fun setupGroupTab(forceRefresh: Boolean = false): Job {
        setupGroupJob?.cancel()
        preloadJob?.cancel()
        selectedGroupLoadJob?.cancel()

        return viewModelScope.launch(ioDispatcher) {
            try {
                if (forceRefresh) {
                    cacheMutex.withLock { groupDataCache.clear() }
                }
                val groups = dataSource.getSubscriptions().map {
                    GroupMapItem(id = it.guid, remarks = it.subscription.remarks)
                }
                val selectedGroup = resolveSelectedGroup(groups)
                val validIds = groups.mapTo(HashSet()) { it.id }
                groupPageFlows.keys.removeAll { it !in validIds }
                groupLoadMutexes.keys.removeAll { it !in validIds }

                _uiState.update {
                    it.copy(
                        groups = groups,
                        selectedGroupId = selectedGroup,
                        selectedGuid = dataSource.getSelectServer()
                    )
                }
                groups.forEach { mutableServersForGroup(it.id) }

                if (groups.isEmpty()) {
                    cacheMutex.withLock { groupDataCache.clear() }
                    return@launch
                }

                val selectedServers = loadGroup(selectedGroup, forceRefresh)
                updateGroupUi(selectedGroup, selectedServers)

                if (!initialPageReady.isCompleted) {
                    initialPageReady.complete(Unit)
                }

                val selectedIndex =
                    groups.indexOfFirst { it.id == selectedGroup }.coerceAtLeast(0)
                val preloadOrder = radialPreloadOrder(groups, selectedIndex)
                preloadJob = viewModelScope.launch(preloadDispatcher) {
                    delay(4000L)
                    preloadOrder.forEach { groupId ->
                        ensureActive()
                        delay(32L)
                        val servers = loadGroup(groupId, forceRefresh)
                        updateGroupUi(groupId, servers)
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to set up group tabs", error)
            } finally {
                if (!initialPageReady.isCompleted) {
                    initialPageReady.complete(Unit)
                }
            }
        }.also { setupGroupJob = it }
    }

    // ---------- Business actions (coroutine-based) ----------
    private fun importBatchConfig(configText: String) {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    importConfigText(configText)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: NpvsPasswordException) {
                    toastError(
                        if (e.wrong) R.string.toast_npvs_password_wrong
                        else R.string.toast_npv_encrypted
                    )
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to import batch config", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private suspend fun importConfigText(configText: String) {
        val (count, countSub) = dataSource.importBatchConfig(
            configText, uiState.value.selectedGroupId, true
        )
        when {
            count > 0 -> {
                toast(dataSource.getString(R.string.title_import_config_count, count))
                setupGroupTab(forceRefresh = true)
            }

            countSub > 0 -> setupGroupTab(forceRefresh = true)
            NetModVault.isNmContent(configText) ->
                toastError(R.string.toast_nm_invalid)

            AngConfigManager.isCrtContent(configText) ->
                toastError(R.string.toast_crt_invalid)

            AngConfigManager.isEncryptedNpvConfig(configText) ->
                toastError(R.string.toast_npv_encrypted)

            else -> toastError(R.string.toast_failure)
        }
    }

    private fun importBatchBytes(bytes: ByteArray, password: String?) {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    importConfigBytes(bytes, password)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: NpvsPasswordException) {
                    toastError(
                        if (e.wrong) R.string.toast_npvs_password_wrong
                        else R.string.toast_npv_encrypted
                    )
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to import binary config", e)
                    toastError(
                        if (NpvsVault.isBinary(bytes)) R.string.toast_npvs_invalid
                        else R.string.toast_failure
                    )
                }
            }
        }
    }

    private suspend fun importConfigBytes(bytes: ByteArray, password: String?) {
        val (count, countSub) = dataSource.importBatchConfigBytes(
            bytes, uiState.value.selectedGroupId, true, password
        )
        if (count > 0) {
            toast(dataSource.getString(R.string.title_import_config_count, count))
            setupGroupTab(forceRefresh = true)
            return
        }
        if (countSub > 0) {
            setupGroupTab(forceRefresh = true)
            return
        }
        if (NpvsVault.isBinary(bytes)) {
            toastError(R.string.toast_npvs_invalid)
            return
        }
        val text = String(bytes, Charsets.UTF_8)
        when {
            NetModVault.isNmContent(text) -> toastError(R.string.toast_nm_invalid)
            AngConfigManager.isCrtContent(text) -> toastError(R.string.toast_crt_invalid)
            AngConfigManager.isEncryptedNpvConfig(text) -> toastError(R.string.toast_npv_encrypted)
            else -> toastError(R.string.toast_failure)
        }
    }

    private fun registerWarp(masque: Boolean) {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val link = if (masque) {
                        WarpRegistrar.registerMasque()
                    } else {
                        WarpRegistrar.registerWireGuard()
                    }
                    importConfigText(link)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Failed to register WARP device", e)
                    toastError(R.string.toast_warp_register_failed)
                }
            }
        }
    }

    private fun importConfigViaSub() {
        val subId = uiState.value.selectedGroupId
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val result = if (subId.isEmpty()) {
                        dataSource.updateConfigViaSubAll()
                    } else {
                        val item = dataSource.getSubscriptionItem(subId) ?: return@withContext
                        dataSource.updateConfigViaSub(SubscriptionCache(subId, item))
                    }
                    when {
                        result.successCount + result.failureCount + result.skipCount == 0 ->
                            toast(R.string.title_update_subscription_no_subscription)

                        result.successCount > 0 && result.failureCount + result.skipCount == 0 ->
                            toast(dataSource.getString(R.string.title_update_config_count, result.configCount))

                        else ->
                            toast(dataSource.getString(R.string.title_update_subscription_result, result.configCount, result.successCount, result.failureCount, result.skipCount))
                    }
                    if (result.configCount > 0) {
                        setupGroupTab(forceRefresh = true)
                        refreshSelectedGuid()
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Subscription update failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun exportAllAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val groupId = uiState.value.selectedGroupId
                    val list = if (groupId.isEmpty() && keywordFilter.isEmpty()) {
                        dataSource.getServerGuidList("")
                    } else {
                        currentServers().map { it.guid }
                    }
                    val ret = dataSource.shareNonCustomConfigsToClipboard(list)
                    if (ret > 0) {
                        toast(dataSource.getString(R.string.title_export_config_count, ret))
                    } else {
                        toastError(R.string.toast_failure)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Export failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeAllServerAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val count =
                        if (uiState.value.selectedGroupId.isEmpty() && keywordFilter.isEmpty()) {
                            dataSource.removeAllServer()
                        } else {
                            val servers = currentServers()
                            servers.groupBy { it.profile.subscriptionId }.forEach { (subId, list) ->
                                dataSource.removeServers(list.map { it.guid }, subId)
                            }
                            servers.size
                        }
                    viewModelScope.launch(ioDispatcher) {
                        cacheMutex.withLock { groupDataCache.clear() }
                    }
                    setupGroupTab(forceRefresh = true)
                    toast(dataSource.getString(R.string.title_del_config_count, count))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Delete all failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeDuplicateServerAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val seen = HashSet<ProfileItem>()
                    val serversByGuid = currentServers().associateBy { it.guid }
                    val duplicates = ArrayList<String>()
                    currentServers().forEach { server ->
                        val profile = server.profile
                        if (!profile.configType.isComplexType()) {
                            val identity = profile.duplicateIdentity()
                            if (!seen.add(identity)) duplicates += server.guid
                        }
                    }
                    duplicates.groupBy { serversByGuid[it]?.profile?.subscriptionId.orEmpty() }
                        .forEach { (subId, list) ->
                            dataSource.removeServers(list, subId)
                        }
                    setupGroupTab(forceRefresh = true)
                    toast(dataSource.getString(R.string.title_del_duplicate_config_count, duplicates.size))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Delete duplicate failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeInvalidServerAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    val count = removeInvalidServerInternal()
                    viewModelScope.launch(ioDispatcher) {
                        cacheMutex.withLock { groupDataCache.clear() }
                        setupGroupTab(forceRefresh = true)
                    }
                    toast(dataSource.getString(R.string.title_del_config_count, count))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Delete invalid failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun removeInvalidServerInternal(): Int {
        val visibleServersOnly =
            uiState.value.selectedGroupId.isNotEmpty() || keywordFilter.isNotBlank()
        return if (visibleServersOnly) {
            currentServers().sumOf { server ->
                dataSource.removeInvalidServerByGuid(server.guid)
            }
        } else {
            dataSource.removeInvalidServersInGroup("")
        }
    }

    private fun sortByTestResultsAsync() {
        launchLoading {
            withContext(ioDispatcher) {
                try {
                    sortByTestResultsInternal()
                    cacheMutex.withLock { groupDataCache.clear() }
                    setupGroupTab(forceRefresh = true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (e: Exception) {
                    LogUtil.e(AppConfig.TAG, "Sort by test results failed", e)
                    toastError(R.string.toast_failure)
                }
            }
        }
    }

    private fun sortByTestResultsInternal() {
        val subs = if (uiState.value.selectedGroupId.isEmpty()) {
            dataSource.getSubsList()
        } else {
            listOf(uiState.value.selectedGroupId)
        }
        subs.forEach { dataSource.sortByTestResultsForSub(it) }
    }

    fun subscriptionIdChanged(id: String) {
        if (_uiState.value.groups.none { it.id == id }) return
        mutableServersForGroup(id)
        if (uiState.value.selectedGroupId != id) {
            dataSource.setSelectedSubscriptionId(id)
            _uiState.update { it.copy(selectedGroupId = id) }
        }
        selectedGroupLoadJob?.cancel()
        selectedGroupLoadJob = viewModelScope.launch(ioDispatcher) {
            try {
                updateGroupUi(id, loadGroup(id))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                LogUtil.e(AppConfig.TAG, "Failed to load selected group: $id", error)
            }
        }
    }

    fun reloadServerList() {
        val groupId = uiState.value.selectedGroupId
        selectedGroupLoadJob?.cancel()
        selectedGroupLoadJob = viewModelScope.launch(ioDispatcher) {
            updateGroupUi(groupId, loadGroup(groupId, forceRefresh = true))
        }
    }

    fun reloadAllGroups(groupIds: List<String>) {
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch(preloadDispatcher) {
            val selected = uiState.value.selectedGroupId
            val order = buildList {
                if (selected in groupIds) add(selected)
                addAll(groupIds.filter { it != selected })
            }
            order.forEachIndexed { index, groupId ->
                ensureActive()
                if (index > 0) delay(32L)
                updateGroupUi(groupId, loadGroup(groupId, forceRefresh = true))
            }
        }
    }

    fun filterConfig(keyword: String) {
        if (keyword == keywordFilter) return
        keywordFilter = keyword
        filterJob?.cancel()
        filterJob = viewModelScope.launch(defaultDispatcher) {
            delay(300L)
            val snapshot = cacheMutex.withLock { groupDataCache.toMap() }
            ensureActive()
            snapshot.forEach { (groupId, servers) ->
                ensureActive()
                updateGroupUi(groupId, servers)
            }
        }
    }

    fun updateSelectedGuid(guid: String) {
        dataSource.setSelectServer(guid)
        _uiState.update { it.copy(selectedGuid = guid) }
    }

    fun refreshSelectedGuid() {
        _uiState.update { it.copy(selectedGuid = dataSource.getSelectServer()) }
    }

    fun removeServerAndRefresh(guid: String) {
        if (guid == uiState.value.selectedGuid) {
            toast(R.string.toast_action_not_allowed)
            return
        }
        viewModelScope.launch(ioDispatcher) {
            dataSource.removeServer(guid)
            cacheMutex.withLock { groupDataCache.clear() }
            setupGroupTab(forceRefresh = true).join()
        }
    }

    fun moveServer(groupId: String, fromPosition: Int, toPosition: Int) {
        val servers = mutableServersForGroup(groupId).value.toMutableList()
        if (!servers.moveItem(fromPosition, toPosition)) return
        val guids = servers.map { it.guid }
        mutableServersForGroup(groupId).value = servers
        // A drag emits several moves; serialize writes so an older order cannot overwrite a newer one.
        val previousPersistenceJob = serverOrderPersistenceJobs[groupId]
        serverOrderPersistenceJobs[groupId] = viewModelScope.launch(ioDispatcher) {
            previousPersistenceJob?.join()
            dataSource.encodeServerList(guids, groupId)
            cacheMutex.withLock { groupDataCache[groupId] = servers }
        }
    }

    // ---------- Testing ----------
    fun cancelAllPing() {
        dataSource.cancelAllPing()
        testingGroupId = null
        _uiState.update {
            it.copy(
                isTesting = false,
                statusText = if (it.isRunning) connectedText else disconnectedText
            )
        }
    }
    fun testAllRealPing(onlyTcp: Boolean = false) {
        dataSource.cancelAllPing()
        val groupId = uiState.value.selectedGroupId
        val servers = currentServers()
        dataSource.clearAllTestDelayResults(servers.map { it.guid })
        if (servers.isEmpty()) {
            _uiState.update { it.copy(isTesting = false) }
            return
        }
        testingGroupId = groupId
        _uiState.update {
            it.copy(
                isTesting = true,
                statusText = if (_uiState.value.isAutoOptimizing)
                    dataSource.getString(R.string.optimizing_status)
                else
                    dataSource.getString(R.string.connection_test_testing)
            )
        }
        viewModelScope.launch(ioDispatcher) {
            cacheMutex.withLock { groupDataCache.remove(groupId) }
            dataSource.sendMsg2TestService(
                TestServiceMessage(
                    key = AppConfig.MSG_MEASURE_CONFIG_START,
                    subscriptionId = groupId,
                    serverGuids = if (keywordFilter.isNotEmpty()) servers.map { it.guid } else emptyList(),
                    onlyTcp = onlyTcp
                )
            )
        }
    }

    fun testCurrentServerRealPing() {
        _uiState.update {
            it.copy(
                statusText = dataSource.getString(R.string.connection_test_testing)
            )
        }
        dataSource.testCurrentServerRealPing()
    }

    // ---------- Auto Optimize ----------
    fun startAutoOptimize() {
        autoOptimizePending = true
        autoConnectBestServers = true
        _uiState.update {
            it.copy(
                isAutoOptimizing = true,
                statusText = dataSource.getString(R.string.optimizing_status)
            )
        }
        testAllRealPing()
    }

    fun cancelAutoOptimize() {
        autoOptimizePending = false
        autoConnectBestServers = false
        _uiState.update { it.copy(isAutoOptimizing = false) }
        cancelAllPing()
    }

    private fun onTestsFinished() {
        viewModelScope.launch(ioDispatcher) {
            cacheMutex.withLock { groupDataCache.clear() }
            testingGroupId = null
            val autoOptimize = autoOptimizePending
            autoOptimizePending = false
            _uiState.update {
                it.copy(
                    isTesting = false,
                    isAutoOptimizing = autoOptimize,
                    statusText = if (it.isRunning) connectedText else disconnectedText
                )
            }
            reloadAllGroups(_uiState.value.groups.map { it.id })
            if (autoOptimize) {
                selectBestServerAndConnect()
            }
        }
    }

    private fun selectBestServerAndConnect() {
        val servers = currentServers()
        val best = servers
            .filter { it.testDelayMillis > 0L }
            .minByOrNull { it.testDelayMillis }
        if (best != null) {
            updateSelectedGuid(best.guid)
            val connectAfterOptimize = autoConnectBestServers
            autoConnectBestServers = false
            _uiState.update { it.copy(isAutoOptimizing = false) }
            toastSuccess(
                dataSource.getString(
                    R.string.optimize_best_selected,
                    best.profile.remarks.ifBlank { best.profile.server.orEmpty() }
                )
            )
            if (connectAfterOptimize) {
                _autoConnectRequest.value = System.currentTimeMillis()
            }
        } else {
            _uiState.update { it.copy(isAutoOptimizing = false) }
            toast(R.string.optimize_no_best_server)
        }
    }

    fun triggerLocateSelectedServer() {
        val selected = dataSource.getSelectServer() ?: return
        val profile = dataSource.decodeServerConfig(selected) ?: return
        val groupId = profile.subscriptionId
        val groupIndex =
            _uiState.value.groups.indexOfFirst { it.id == groupId }.takeIf { it >= 0 } ?: return
        viewModelScope.launch(ioDispatcher) {
            val position =
                loadGroup(groupId).indexOfFirst { it.guid == selected }.takeIf { it >= 0 }
                    ?: return@launch
            _uiState.update {
                it.copy(locateTarget = LocateTarget(groupId, groupIndex, position))
            }
        }
    }

    fun getPosition(guid: String): Int = currentServers().indexOfFirst { it.guid == guid }

    private fun consumeLocateTarget(target: LocateTarget) {
        _uiState.update { state ->
            if (state.locateTarget == target) state.copy(locateTarget = null) else state
        }
    }

    // ---------- Running state ----------
    fun markConnecting() {
        if (_uiState.value.isRunning || _uiState.value.isConnecting) return
        _uiState.update {
            it.copy(
                isConnecting = true,
                statusText = dataSource.getString(R.string.connection_connecting)
            )
        }
        startConnectWatchdog()
    }

    private fun startConnectWatchdog() {
        connectWatchdogJob?.cancel()
        connectWatchdogJob = viewModelScope.launch(defaultDispatcher) {
            delay(CONNECT_WATCHDOG_MS)
            val snapshot = _uiState.value
            if (snapshot.isConnecting && !snapshot.isRunning) {
                _uiState.update {
                    it.copy(
                        isConnecting = false,
                        statusText = disconnectedText
                    )
                }
                dataSource.sendMsg2Service(AppConfig.MSG_STATE_STOP, "")
                if (!maybeAutoFallback()) {
                    toastError(dataSource.getString(R.string.connection_timeout))
                }
            }
        }
    }

    private fun autoFallbackMax(): Int =
        MmkvManager.decodeSettingsString(AppConfig.PREF_AUTO_FALLBACK_MAX, "3")
            ?.toIntOrNull()?.coerceIn(1, 10) ?: 3

    private fun maybeAutoFallback(): Boolean {
        if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_AUTO_FALLBACK_ENABLED, true)) return false
        val max = autoFallbackMax()
        if (fallbackAttempts >= max) return false
        val next = nextServerGuid() ?: return false
        fallbackAttempts++
        updateSelectedGuid(next)
        _uiState.update {
            it.copy(statusText = dataSource.getString(R.string.auto_fallback_status, fallbackAttempts, max))
        }
        fallbackJob?.cancel()
        fallbackJob = viewModelScope.launch {
            // the old service needs a moment to fully stop before the next attempt starts
            delay(800)
            _autoConnectRequest.value = System.currentTimeMillis()
        }
        return true
    }

    private fun nextServerGuid(): String? {
        val servers = currentServers()
        if (servers.size < 2) return null
        val current = uiState.value.selectedGuid ?: return servers.first().guid
        val start = servers.indexOfFirst { it.guid == current }
        if (start < 0) return servers.first().guid
        for (offset in 1..servers.size) {
            val guid = servers[(start + offset) % servers.size].guid
            if (guid != current) return guid
        }
        return null
    }

    private fun updateBlockPageCheck(running: Boolean) {
        if (!running) {
            blockPageJob?.cancel()
            blockPageJob = null
            return
        }
        if (blockPageJob?.isActive == true) return
        if (!MmkvManager.decodeSettingsBool(AppConfig.PREF_BLOCK_PAGE_CHECK_ENABLED, true)) return
        blockPageWarned = false
        blockPageJob = viewModelScope.launch(ioDispatcher) {
            delay(15_000)
            while (true) {
                if (BlockPageDetector.isIntercepted() && !blockPageWarned) {
                    blockPageWarned = true
                    toastError(dataSource.getString(R.string.block_page_detected))
                }
                delay(BLOCK_PAGE_CHECK_MS)
            }
        }
    }

    fun cancelConnectingAttempt() {
        connectWatchdogJob?.cancel()
        connectWatchdogJob = null
        fallbackJob?.cancel()
        fallbackJob = null
        fallbackAttempts = 0
        _uiState.update { state ->
            if (state.isConnecting) state.copy(isConnecting = false, statusText = disconnectedText)
            else state
        }
    }

    private fun updateRunningState(running: Boolean, clearTestingText: Boolean = true) {
        connectWatchdogJob?.cancel()
        connectWatchdogJob = null
        if (running) fallbackAttempts = 0
        _uiState.update { state ->
            state.copy(
                isRunning = running,
                isConnecting = false,
                statusText = if (!clearTestingText && state.isTesting) state.statusText
                else if (running) connectedText else disconnectedText
            )
        }
        _trafficState.update {
            it.copy(connectedAtMs = if (running) System.currentTimeMillis() else null)
        }
        if (running) {
            prevTrafficUplink = 0L
            prevTrafficDownlink = 0L
            hasPrevTraffic = false
            lastTrafficQueryTime = System.currentTimeMillis()
        }
        updateBlockPageCheck(running)
    }

    private fun formatSpeed(bytesPerSec: Long): String {
        val kb = bytesPerSec / 1024.0
        val mb = bytesPerSec / (1024.0 * 1024.0)
        return when {
            mb >= 1.0 -> String.format("%.2f MB/s", mb)
            kb >= 1.0 -> String.format("%.1f KB/s", kb)
            else -> "$bytesPerSec B/s"
        }
    }

    private fun formatBytes(bytes: Long): String {
        val kb = bytes / 1024.0
        val mb = bytes / (1024.0 * 1024.0)
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return when {
            gb >= 1.0 -> String.format("%.2f GB", gb)
            mb >= 1.0 -> String.format("%.2f MB", mb)
            kb >= 1.0 -> String.format("%.1f KB", kb)
            else -> "$bytes B"
        }
    }

    override fun onCleared() {
        connectWatchdogJob?.cancel()
        fallbackJob?.cancel()
        blockPageJob?.cancel()
        setupGroupJob?.cancel()
        preloadJob?.cancel()
        selectedGroupLoadJob?.cancel()
        reloadJob?.cancel()
        filterJob?.cancel()
        cancelAllPing()
        dataSource.close()
        super.onCleared()
    }

    private fun parseLatencyFromContent(content: String): Int {
        // Content format: "Success: Connection took 45ms" or similar
        val regex = """(\d+)ms""".toRegex()
        val match = regex.find(content)
        return match?.groupValues?.get(1)?.toIntOrNull() ?: 0
    }

    // ---------- Factory ----------
    class Factory(private val application: Application, private val dataSource: MainDataSource) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(MainViewModel::class.java)) {
                return MainViewModel(application, dataSource) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
