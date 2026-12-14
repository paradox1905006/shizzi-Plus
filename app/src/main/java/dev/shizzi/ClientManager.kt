package dev.shizzi

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** One row of the Devices screen. [sessionRx]/[totalRx] are the device's upload, [sessionTx]/[totalTx] its download. */
data class DeviceUi(
    val mac: String,
    val title: String,
    val address: String,
    val isConnected: Boolean,
    val isBlocked: Boolean,
    val isBlockedByLimit: Boolean,
    val sessionRx: Long,
    val sessionTx: Long,
    val totalRx: Long,
    val totalTx: Long,
    val limitBytes: Long,
    val nickname: String,
)

data class ClientsUiState(
    val devices: List<DeviceUi> = emptyList(),
    val masterCapBytes: Long = 0,
    val isSessionActive: Boolean = false,
    val sessionUsedBytes: Long = 0,
    val isUsageAvailable: Boolean = true,
    val usageNote: String = "",
    val isBlockAvailable: Boolean = true,
    val blockNote: String = "",
    val error: String = "",
    val debug: String = "",
    val hasLoaded: Boolean = false,
    val history: List<HistoryEntry> = emptyList(),
)

/**
 * Shizzi+: the app-side brain for hotspot devices. While a Shizzi+ session is
 * up, or the Devices screen is open, it polls the shell helper every few
 * seconds, adds up each device's usage, blocks a device that reaches its limit,
 * and stops the session when the combined usage reaches the master cap.
 */
class ClientManager private constructor(private val app: Context) {

    private val store = ClientStore(app)
    private val client = TetherClient()
    private val alerts = HotspotAlerts(app)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()

    private val devices = LinkedHashMap<String, KnownDevice>()
    private var connected = emptySet<String>()
    private var snapshotNotes = SnapshotNotes()

    private val mutableState = MutableStateFlow(ClientsUiState())
    val state: StateFlow<ClientsUiState> = mutableState.asStateFlow()

    private val mutableMessages = MutableSharedFlow<String>(extraBufferCapacity = MESSAGE_BUFFER)

    /** Short results of actions, for a toast. */
    val messages: SharedFlow<String> = mutableMessages.asSharedFlow()

    @Volatile
    private var isSessionUp = false

    @Volatile
    private var isScreenVisible = false

    private var loop: Job? = null

    private var sessionStart = 0L
    private var peakDevices = 0
    private var lastTraffic = Traffic()
    private var isCapFired = false
    private var pendingEndReason: String? = null
    private val failedLimitBlocks = mutableSetOf<String>()

    init {
        devices.putAll(store.devices())
        publish()
    }

    /** Called by the session service on every state change. */
    fun onSessionState(session: SessionUiState) {
        scope.launch {
            mutex.withLock { handleSession(session) }
            updateLoop()
        }
    }

    fun setScreenVisible(isVisible: Boolean) {
        isScreenVisible = isVisible
        updateLoop()
    }

    fun refreshNow() {
        scope.launch { pollOnce() }
    }

    fun setBlocked(mac: String, isBlocked: Boolean) {
        scope.launch {
            val problem = client.setClientBlocked(mac, isBlocked)
            mutex.withLock {
                val device = devices[mac] ?: KnownDevice(mac)
                if (problem == null) {
                    val liftsLimit = !isBlocked && isLimitReached(device.limitBytes, device.totalBytes)
                    devices[mac] = device.copy(
                        isBlocked = isBlocked,
                        isBlockedByLimit = false,
                        limitBytes = if (liftsLimit) 0 else device.limitBytes,
                    )
                    failedLimitBlocks.remove(mac)
                    SessionLog.info("hotspot device $mac ${if (isBlocked) "blocked" else "unblocked"} by user")
                    mutableMessages.tryEmit(
                        app.getString(if (isBlocked) R.string.msg_blocked else R.string.msg_unblocked, device.title),
                    )
                } else {
                    SessionLog.warn("hotspot device $mac block change failed: $problem")
                    mutableMessages.tryEmit(app.getString(R.string.msg_block_failed, problem))
                }
                persistAndPublish()
            }
        }
    }

    fun setLimit(mac: String, bytes: Long) = edit(mac) { device -> device.copy(limitBytes = bytes.coerceAtLeast(0)) }

    fun setNickname(mac: String, nickname: String) = edit(mac) { device -> device.copy(nickname = nickname.trim()) }

    /** Zeroes a device's usage; a device blocked by its limit is let back in. */
    fun resetUsage(mac: String) {
        val wasBlockedByLimit = devices[mac]?.isBlockedByLimit == true
        edit(mac) { device -> device.copy(totalRx = 0, totalTx = 0, sessionRx = 0, sessionTx = 0) }
        failedLimitBlocks.remove(mac)
        if (wasBlockedByLimit) setBlocked(mac, false)
    }

    fun setMasterCap(bytes: Long) {
        store.masterCapBytes = bytes.coerceAtLeast(0)
        scope.launch { mutex.withLock { publish() } }
    }

    fun clearHistory() {
        store.clearHistory()
        scope.launch { mutex.withLock { publish() } }
    }

    private fun edit(mac: String, change: (KnownDevice) -> KnownDevice) {
        scope.launch {
            mutex.withLock {
                devices[mac] = change(devices[mac] ?: KnownDevice(mac))
                persistAndPublish()
            }
        }
    }

    private fun updateLoop() {
        synchronized(this) {
            val isNeeded = isSessionUp || isScreenVisible
            when {
                isNeeded && loop?.isActive != true -> loop = scope.launch { pollForever() }
                !isNeeded && loop != null -> {
                    loop?.cancel()
                    loop = null
                    releaseHelper()
                }
            }
        }
    }

    /** Never ends a helper that holds a live session; only a helper started for polling alone. */
    private fun releaseHelper() {
        if (SessionService.isRunning) client.unbind() else client.unbindAndStopDaemon()
    }

    private suspend fun pollForever() {
        while (scope.isActive) {
            val isOk = pollOnce()
            delay(if (isOk) POLL_MS else RETRY_MS)
        }
    }

    private suspend fun pollOnce(): Boolean {
        val reply = runCatching { client.clients() }
        val snapshot = reply.mapCatching(::parseSnapshot)

        return mutex.withLock {
            val failure = snapshot.exceptionOrNull()
            when {
                failure != null -> {
                    publish(error = failure.message ?: failure.javaClass.simpleName)
                    false
                }
                snapshot.getOrThrow().error != null -> {
                    publish(error = snapshot.getOrThrow().error.orEmpty())
                    false
                }
                else -> {
                    applySnapshot(snapshot.getOrThrow())
                    true
                }
            }
        }
    }

    private suspend fun applySnapshot(snapshot: ClientSnapshot) {
        val now = System.currentTimeMillis()
        connected = snapshot.clients.map(SnapshotClient::mac).toSet()
        snapshotNotes = SnapshotNotes(
            isUsageAvailable = snapshot.usageAvailable,
            usageNote = snapshot.usageNote,
            isBlockAvailable = snapshot.blockAvailable,
            blockNote = snapshot.blockNote,
            debug = snapshot.debug,
        )

        snapshot.clients.forEach { seen ->
            val old = devices[seen.mac] ?: KnownDevice(seen.mac)
            var updated = old.copy(
                hostname = seen.name.ifBlank { old.hostname },
                lastIp = seen.ip.ifBlank { old.lastIp },
                lastSeen = now,
            )
            if (seen.hasStats && snapshot.usageAvailable) {
                val current = RawCounters(seen.rx, seen.tx, seen.connectedSeconds)
                val delta = usageDelta(old.raw, current)
                updated = updated.copy(
                    totalRx = updated.totalRx + delta.rx,
                    totalTx = updated.totalTx + delta.tx,
                    sessionRx = updated.sessionRx + delta.rx,
                    sessionTx = updated.sessionTx + delta.tx,
                    hasRaw = true,
                    rawRx = seen.rx,
                    rawTx = seen.tx,
                    rawConnected = seen.connectedSeconds,
                )
            }
            devices[seen.mac] = updated
        }

        snapshot.blockedMacs?.let(::reconcileBlocked)
        enforceLimits(snapshot.blockAvailable)
        persistAndPublish()
    }

    /** The hotspot's own list is the truth; a block made elsewhere shows up here too. */
    private fun reconcileBlocked(blocked: Set<String>) {
        blocked.filter { mac -> mac !in devices }.forEach { mac -> devices[mac] = KnownDevice(mac, isBlocked = true) }
        devices.values.toList().forEach { device ->
            val isBlocked = device.mac in blocked
            if (device.isBlocked != isBlocked) {
                devices[device.mac] = device.copy(
                    isBlocked = isBlocked,
                    isBlockedByLimit = device.isBlockedByLimit && isBlocked,
                )
            }
        }
    }

    private suspend fun enforceLimits(isBlockAvailable: Boolean) {
        devices.values.toList()
            .filter { device -> !device.isBlocked && isLimitReached(device.limitBytes, device.totalBytes) }
            .forEach { device ->
                val problem = if (isBlockAvailable) client.setClientBlocked(device.mac, true) else snapshotNotes.blockNote
                when {
                    problem == null -> {
                        devices[device.mac] = device.copy(isBlocked = true, isBlockedByLimit = true)
                        SessionLog.info("hotspot device ${device.mac} reached its limit and was blocked")
                        alerts.deviceBlocked(device.title, device.mac, device.limitBytes)
                    }
                    failedLimitBlocks.add(device.mac) -> {
                        SessionLog.warn("hotspot device ${device.mac} reached its limit but could not be blocked: $problem")
                        alerts.blockFailed(device.title, device.mac, problem.orEmpty())
                    }
                }
            }
    }

    private fun handleSession(session: SessionUiState) {
        val isUp = session.status == UiStatus.CONNECTED
        isSessionUp = isUp

        when {
            isUp -> {
                if (sessionStart == 0L) beginSession()
                lastTraffic = session.traffic
                peakDevices = maxOf(peakDevices, session.clientCount)

                val used = session.traffic.up + session.traffic.down
                val cap = store.masterCapBytes
                if (!isCapFired && isLimitReached(cap, used)) fireCap(cap, used)
                publish()
            }
            sessionStart != 0L && (session.status == UiStatus.READY || session.status == UiStatus.ERROR) ->
                endSession(session)
        }
    }

    private fun beginSession() {
        sessionStart = System.currentTimeMillis()
        peakDevices = 0
        lastTraffic = Traffic()
        isCapFired = false
        pendingEndReason = null
        failedLimitBlocks.clear()
        devices.values.toList().forEach { device ->
            devices[device.mac] = device.copy(sessionRx = 0, sessionTx = 0)
        }
        store.saveDevices(devices.values)
        SessionLog.info("hotspot session recording started")
    }

    private fun fireCap(cap: Long, used: Long) {
        isCapFired = true
        pendingEndReason = app.getString(R.string.history_reason_cap, Traffic.format(cap))
        SessionLog.warn("master data cap reached (${Traffic.format(used)} of ${Traffic.format(cap)}); stopping the session")
        alerts.capReached(cap, used)
        SessionService.stop(app)
    }

    private fun endSession(session: SessionUiState) {
        val reason = pendingEndReason
            ?: session.lastError.takeIf { session.status == UiStatus.ERROR && it.isNotBlank() }?.take(MAX_REASON)
            ?: app.getString(R.string.history_reason_stopped)

        store.addHistory(
            HistoryEntry(
                startedAt = sessionStart,
                endedAt = System.currentTimeMillis(),
                bytesDown = lastTraffic.down,
                bytesUp = lastTraffic.up,
                peakDevices = peakDevices,
                endReason = reason,
                devices = devices.values
                    .filter { device -> device.sessionRx + device.sessionTx > 0 }
                    .map { device -> HistoryDevice(device.mac, device.title, device.sessionRx, device.sessionTx) },
            ),
        )
        SessionLog.info("hotspot session recorded: $reason")

        sessionStart = 0L
        lastTraffic = Traffic()
        pendingEndReason = null
        publish()
    }

    private fun persistAndPublish() {
        store.saveDevices(devices.values)
        publish()
    }

    private fun publish(error: String = "") {
        val rows = devices.values
            .sortedWith(compareByDescending<KnownDevice> { it.mac in connected }.thenByDescending { it.lastSeen })
            .map { device ->
                DeviceUi(
                    mac = device.mac,
                    title = device.title,
                    address = device.lastIp,
                    isConnected = device.mac in connected,
                    isBlocked = device.isBlocked,
                    isBlockedByLimit = device.isBlockedByLimit,
                    sessionRx = device.sessionRx,
                    sessionTx = device.sessionTx,
                    totalRx = device.totalRx,
                    totalTx = device.totalTx,
                    limitBytes = device.limitBytes,
                    nickname = device.nickname,
                )
            }

        mutableState.value = ClientsUiState(
            devices = rows,
            masterCapBytes = store.masterCapBytes,
            isSessionActive = sessionStart != 0L,
            sessionUsedBytes = lastTraffic.up + lastTraffic.down,
            isUsageAvailable = snapshotNotes.isUsageAvailable,
            usageNote = snapshotNotes.usageNote,
            isBlockAvailable = snapshotNotes.isBlockAvailable,
            blockNote = snapshotNotes.blockNote,
            debug = snapshotNotes.debug,
            error = error,
            hasLoaded = true,
            history = store.history(),
        )
    }

    private data class SnapshotNotes(
        val isUsageAvailable: Boolean = true,
        val usageNote: String = "",
        val isBlockAvailable: Boolean = true,
        val blockNote: String = "",
        val debug: String = "",
    )

    companion object {
        private const val POLL_MS = 3_000L
        private const val RETRY_MS = 10_000L
        private const val MESSAGE_BUFFER = 8
        private const val MAX_REASON = 120

        @Volatile
        private var instance: ClientManager? = null

        fun get(context: Context): ClientManager =
            instance ?: synchronized(this) {
                instance ?: ClientManager(context.applicationContext).also { instance = it }
            }
    }
}
