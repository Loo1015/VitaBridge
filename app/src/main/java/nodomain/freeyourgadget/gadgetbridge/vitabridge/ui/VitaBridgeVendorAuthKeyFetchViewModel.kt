/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.graphics.Bitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.slf4j.LoggerFactory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.AuthKeyProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.FetchedDeviceKey
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.MiFitnessRegion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.MiHomeRegion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.OkHttpVendorTransport
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.QrChallenge
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthKeyMatcher
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthKeySecurity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorCookie
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorHttpTransport
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorQrCodeRenderer
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.XiaomiAuthSession
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.XiaomiCloudKeyFetcher
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.XiaomiLoginStepResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.XiaomiPendingPasswordState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.ZeppCloudKeyFetcher
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.ZeppRegion

/**
 * Single-flight state holder for [VitaBridgeVendorAuthKeyFetchActivity].
 *
 * Guarantees at most one active network flow, guards every emission with a monotonic
 * [sessionGeneration] counter, and wipes all in-memory credentials and cookies on completion,
 * failure, provider/mode switch, cancellation, or [onCleared].
 */
class VitaBridgeVendorAuthKeyFetchViewModel(
    private val transportFactory: () -> VendorHttpTransport = { OkHttpVendorTransport() },
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val renderDispatcher: CoroutineDispatcher = Dispatchers.Default,
    private val deviceIdProvider: () -> String = { XiaomiCloudKeyFetcher.generateDeviceId() },
    private val clockMs: () -> Long = System::currentTimeMillis,
) : ViewModel() {

    enum class AuthSubMode { QR, PASSWORD }

    enum class WorkingStage {
        SIGNING_IN,
        WAITING_FOR_APPROVAL,
        FETCHING_DEVICES,
        COMPLETING_TWO_FACTOR,
    }

    data class SelectionOptions(
        val provider: AuthKeyProvider = AuthKeyProvider.MI_FITNESS,
        val subMode: AuthSubMode = AuthSubMode.QR,
        val zeppRegion: ZeppRegion = ZeppRegion.CHINA,
        val miHomeRegion: MiHomeRegion = MiHomeRegion.CN,
        val miFitnessRegion: MiFitnessRegion? = MiFitnessRegion.DEFAULT,
    )

    sealed class UiState {
        data object Idle : UiState()
        data class Working(val stage: WorkingStage) : UiState()
        data class QrReady(
            val challenge: QrChallenge,
            val qrBitmap: Bitmap,
            val requestId: Long,
            val autoOpenBrowser: Boolean = false,
            val expiresAtMs: Long = 0L,
        ) : UiState()
        data class CaptchaRequired(
            val imageBytes: ByteArray,
            val requestId: Long,
            val isRetry: Boolean = false,
        ) : UiState()
        data class TwoFactorRequired(
            val notificationUrl: String,
            val prefillCookies: List<VendorCookie>,
            val requestId: Long,
        ) : UiState()

        data class DevicesReady(
            val devices: List<FetchedDeviceKey>,
            val provider: AuthKeyProvider,
        ) : UiState()

        data class Error(val kind: VendorAuthException.ErrorKind) : UiState()
    }

    sealed class BackgroundReturnNotice {
        data object ApprovedFetchingDevices : BackgroundReturnNotice()
        data class DevicesFound(val count: Int) : BackgroundReturnNotice()
        data class CompletedWithError(val kind: VendorAuthException.ErrorKind) : BackgroundReturnNotice()
    }

    private val _options = MutableStateFlow(SelectionOptions())
    val options: StateFlow<SelectionOptions> = _options.asStateFlow()

    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _backgroundReturnEvents = MutableSharedFlow<BackgroundReturnNotice>(extraBufferCapacity = 4)
    val backgroundReturnEvents: SharedFlow<BackgroundReturnNotice> = _backgroundReturnEvents.asSharedFlow()

    var targetMac: String = ""
        private set
    var targetName: String = ""
        private set

    private var initialized = false
    private var activeJob: Job? = null
    private var sessionGeneration: Long = 0L
    private var requestCounter: Long = 0L

    private var activeTransport: VendorHttpTransport? = null
    private var pendingPassword: XiaomiPendingPasswordState? = null
    private var activeXiaomiService: XiaomiCloudKeyFetcher.TargetService? = null
    private var configuredDeviceIdProvider: (() -> String)? = null
    private var rateLimitUntilReader: () -> Long = { 0L }
    private var rateLimitUntilWriter: (Long) -> Unit = {}
    @Volatile
    private var inForeground: Boolean = true
    private val foregroundResumeSignals = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    fun onHostForegroundChanged(foreground: Boolean) {
        inForeground = foreground
        if (foreground) {
            foregroundResumeSignals.tryEmit(Unit)
        }
    }

    fun configureDeviceIdentity(
        deviceIdProvider: () -> String,
        getRateLimitUntilMs: () -> Long,
        setRateLimitUntilMs: (Long) -> Unit,
    ) {
        configuredDeviceIdProvider = deviceIdProvider
        rateLimitUntilReader = getRateLimitUntilMs
        rateLimitUntilWriter = setRateLimitUntilMs
    }

    fun initialize(
        defaultProvider: AuthKeyProvider,
        targetMac: String,
        targetName: String,
        defaultZeppRegion: ZeppRegion,
    ) {
        if (initialized) return
        initialized = true
        this.targetMac = targetMac
        this.targetName = targetName
        val defaultMiHomeRegion = if (defaultZeppRegion == ZeppRegion.CHINA) {
            MiHomeRegion.CN
        } else {
            MiHomeRegion.SG
        }
        val defaultMiFitnessRegion = if (defaultZeppRegion == ZeppRegion.CHINA) {
            MiFitnessRegion.DEFAULT
        } else {
            MiFitnessRegion.SG
        }
        _options.value = SelectionOptions(
            provider = defaultProvider,
            zeppRegion = defaultZeppRegion,
            miHomeRegion = defaultMiHomeRegion,
            miFitnessRegion = defaultMiFitnessRegion,
        )
    }

    fun selectProvider(provider: AuthKeyProvider) {
        if (_options.value.provider == provider) return
        resetSession(UiState.Idle)
        _options.value = _options.value.copy(provider = provider)
    }

    fun selectSubMode(subMode: AuthSubMode) {
        if (_options.value.subMode == subMode) return
        resetSession(UiState.Idle)
        _options.value = _options.value.copy(subMode = subMode)
    }

    fun selectZeppRegion(region: ZeppRegion) {
        if (_options.value.zeppRegion == region) return
        resetSession(UiState.Idle)
        _options.value = _options.value.copy(zeppRegion = region)
    }

    fun selectMiHomeRegion(region: MiHomeRegion) {
        if (_options.value.miHomeRegion == region) return
        resetSession(UiState.Idle)
        _options.value = _options.value.copy(miHomeRegion = region)
    }

    fun selectMiFitnessRegion(region: MiFitnessRegion?) {
        if (_options.value.miFitnessRegion == region) return
        resetSession(UiState.Idle)
        _options.value = _options.value.copy(miFitnessRegion = region)
    }

    fun cancelFlow() {
        resetSession(UiState.Idle)
    }

    fun onCaptchaCancelled() {
        resetSession(UiState.Idle)
    }

    fun onTwoFactorCancelled() {
        resetSession(UiState.Idle)
    }

    fun isCoolingDown(): Boolean = clockMs() < rateLimitUntilReader()

    private fun buildXiaomiFetcher(transport: VendorHttpTransport): XiaomiCloudKeyFetcher {
        val idProvider = configuredDeviceIdProvider ?: deviceIdProvider
        return XiaomiCloudKeyFetcher(
            transport = transport,
            clockMs = clockMs,
            deviceId = idProvider(),
        )
    }

    fun startXiaomiLogin(locale: String, openBrowserAfter: Boolean = false) {
        val state = _uiState.value
        if (state is UiState.Working) return
        if (isCoolingDown()) {
            resetSession(UiState.Error(VendorAuthException.ErrorKind.RATE_LIMITED))
            return
        }
        val opts = _options.value
        val service = targetServiceFor(opts.provider) ?: return
        resetSession(UiState.Working(WorkingStage.SIGNING_IN))
        val gen = sessionGeneration
        val transport = transportFactory()
        activeTransport = transport
        activeXiaomiService = service

        activeJob = viewModelScope.launch {
            try {
                val fetcher = buildXiaomiFetcher(transport)
                val challenge = withContext(ioDispatcher) {
                    fetcher.startQrLogin(service, locale)
                }
                if (gen != sessionGeneration) return@launch

                val bitmap = withContext(renderDispatcher) {
                    VendorQrCodeRenderer.render(challenge.loginUrl, 512)
                }
                if (gen != sessionGeneration) return@launch
                val expiresAtMs = clockMs() + challenge.timeoutSec.coerceIn(30, 600) * 1000L
                emitIfCurrent(
                    gen,
                    UiState.QrReady(
                        challenge = challenge,
                        qrBitmap = bitmap,
                        requestId = ++requestCounter,
                        autoOpenBrowser = openBrowserAfter,
                        expiresAtMs = expiresAtMs,
                    ),
                )

                val session = withContext(ioDispatcher) {
                    fetcher.awaitQrApproval(
                        challenge = challenge,
                        service = service,
                        isForeground = { inForeground },
                        resumeSignal = foregroundResumeSignals,
                    )
                }
                if (gen != sessionGeneration) return@launch

                fetchXiaomiDevicesAndEmit(gen, fetcher, session, opts)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (auth: VendorAuthException) {
                LOG.warn("Xiaomi login failed: kind={}, cause={}", auth.kind, auth.cause?.javaClass?.simpleName ?: "none")
                if (auth.kind == VendorAuthException.ErrorKind.RATE_LIMITED) {
                    rateLimitUntilWriter(clockMs() + RATE_LIMIT_COOLDOWN_MS)
                }
                emitIfCurrent(gen, UiState.Error(auth.kind))
                if (gen == sessionGeneration && !inForeground && isBackgroundReturnError(auth.kind)) {
                    _backgroundReturnEvents.tryEmit(BackgroundReturnNotice.CompletedWithError(auth.kind))
                }
            } catch (t: Throwable) {
                LOG.warn("Xiaomi login unexpected error: type={}", t.javaClass.simpleName)
                emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE))
                if (gen == sessionGeneration && !inForeground) {
                    _backgroundReturnEvents.tryEmit(
                        BackgroundReturnNotice.CompletedWithError(VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE),
                    )
                }
            } finally {
                transport.clearCookies()
                if (activeTransport === transport) {
                    activeTransport = null
                    activeXiaomiService = null
                }
            }
        }
    }

    fun submitXiaomiPassword(username: String, passwordChars: CharArray, locale: String) {
        val opts = _options.value
        if (opts.provider != AuthKeyProvider.MI_FITNESS) {
            VendorAuthKeySecurity.zeroChars(passwordChars)
            return
        }
        val service = XiaomiCloudKeyFetcher.TargetService.MI_FITNESS
        resetSession(UiState.Working(WorkingStage.SIGNING_IN))
        val gen = sessionGeneration
        val transport = transportFactory()
        activeTransport = transport
        activeXiaomiService = service

        activeJob = viewModelScope.launch {
            var keepSessionAlive = false
            try {
                val fetcher = buildXiaomiFetcher(transport)
                val stepResult = withContext(ioDispatcher) {
                    fetcher.startPasswordLogin(
                        service = service,
                        username = username,
                        passwordChars = passwordChars,
                        locale = locale,
                    )
                }
                if (gen != sessionGeneration) {
                    if (stepResult is XiaomiLoginStepResult.CaptchaRequired) stepResult.pending.wipe()
                    if (stepResult is XiaomiLoginStepResult.TwoFactorRequired) stepResult.pending.wipe()
                    return@launch
                }
                keepSessionAlive = handleXiaomiStepResult(gen, fetcher, stepResult, opts)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (auth: VendorAuthException) {
                emitIfCurrent(gen, UiState.Error(auth.kind))
            } catch (_: Throwable) {
                emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE))
            } finally {
                VendorAuthKeySecurity.zeroChars(passwordChars)
                if (!keepSessionAlive) {
                    wipePendingAndTransportIfMatches(transport)
                }
            }
        }
    }

    fun submitCaptchaCode(captchaCode: String) {
        val pending = pendingPassword ?: run {
            resetSession(UiState.Idle)
            return
        }
        val transport = activeTransport ?: run {
            resetSession(UiState.Idle)
            return
        }
        val service = activeXiaomiService ?: run {
            resetSession(UiState.Idle)
            return
        }
        val opts = _options.value

        sessionGeneration++
        val gen = sessionGeneration
        activeJob?.cancel()
        pendingPassword = null
        _uiState.value = UiState.Working(WorkingStage.SIGNING_IN)

        activeJob = viewModelScope.launch {
            var keepSessionAlive = false
            try {
                val fetcher = buildXiaomiFetcher(transport)
                val stepResult = withContext(ioDispatcher) {
                    fetcher.startPasswordLogin(
                        service = service,
                        username = pending.username,
                        passwordChars = CharArray(0),
                        locale = pending.locale,
                        captchaCode = captchaCode,
                        pending = pending,
                    )
                }
                if (gen != sessionGeneration) {
                    if (stepResult is XiaomiLoginStepResult.CaptchaRequired) stepResult.pending.wipe()
                    if (stepResult is XiaomiLoginStepResult.TwoFactorRequired) stepResult.pending.wipe()
                    return@launch
                }
                keepSessionAlive = handleXiaomiStepResult(gen, fetcher, stepResult, opts)
            } catch (cancel: CancellationException) {
                pending.wipe()
                throw cancel
            } catch (auth: VendorAuthException) {
                pending.wipe()
                emitIfCurrent(gen, UiState.Error(auth.kind))
            } catch (_: Throwable) {
                pending.wipe()
                emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE))
            } finally {
                if (!keepSessionAlive) {
                    wipePendingAndTransportIfMatches(transport)
                }
            }
        }
    }

    fun retryCaptcha() {
        val pending = pendingPassword ?: run {
            resetSession(UiState.Idle)
            return
        }
        val transport = activeTransport ?: run {
            resetSession(UiState.Idle)
            return
        }
        val service = activeXiaomiService ?: run {
            resetSession(UiState.Idle)
            return
        }
        val opts = _options.value
        sessionGeneration++
        val gen = sessionGeneration
        activeJob?.cancel()
        pendingPassword = null
        _uiState.value = UiState.Working(WorkingStage.SIGNING_IN)
        activeJob = viewModelScope.launch {
            var keepSessionAlive = false
            try {
                val fetcher = buildXiaomiFetcher(transport)
                val stepResult = withContext(ioDispatcher) {
                    fetcher.startPasswordLogin(
                        service = service,
                        username = pending.username,
                        passwordChars = CharArray(0),
                        locale = pending.locale,
                        pending = pending,
                    )
                }
                if (gen != sessionGeneration) {
                    if (stepResult is XiaomiLoginStepResult.CaptchaRequired) stepResult.pending.wipe()
                    if (stepResult is XiaomiLoginStepResult.TwoFactorRequired) stepResult.pending.wipe()
                    return@launch
                }
                keepSessionAlive = handleXiaomiStepResult(gen, fetcher, stepResult, opts)
            } catch (cancel: CancellationException) {
                pending.wipe()
                throw cancel
            } catch (auth: VendorAuthException) {
                pending.wipe()
                emitIfCurrent(gen, UiState.Error(auth.kind))
            } catch (_: Throwable) {
                pending.wipe()
                emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE))
            } finally {
                if (!keepSessionAlive) {
                    wipePendingAndTransportIfMatches(transport)
                }
            }
        }
    }

    fun onTwoFactorIntercepted(
        interceptedUrl: String,
        mergedCookiesByUrl: List<Pair<String, String>>,
    ) {
        val pending = pendingPassword ?: run {
            resetSession(UiState.Idle)
            return
        }
        val transport = activeTransport ?: run {
            resetSession(UiState.Idle)
            return
        }
        val service = activeXiaomiService ?: run {
            resetSession(UiState.Idle)
            return
        }
        val opts = _options.value

        sessionGeneration++
        val gen = sessionGeneration
        activeJob?.cancel()
        pendingPassword = null
        _uiState.value = UiState.Working(WorkingStage.COMPLETING_TWO_FACTOR)

        activeJob = viewModelScope.launch {
            try {
                val fetcher = buildXiaomiFetcher(transport)
                val session = withContext(ioDispatcher) {
                    fetcher.completeTwoFactor(
                        service = service,
                        interceptedUrl = interceptedUrl,
                        mergedCookiesByUrl = mergedCookiesByUrl,
                        pending = pending,
                    )
                }
                if (gen != sessionGeneration) return@launch
                fetchXiaomiDevicesAndEmit(gen, fetcher, session, opts)
            } catch (cancel: CancellationException) {
                pending.wipe()
                throw cancel
            } catch (auth: VendorAuthException) {
                pending.wipe()
                emitIfCurrent(gen, UiState.Error(auth.kind))
            } catch (_: Throwable) {
                pending.wipe()
                emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE))
            } finally {
                wipePendingAndTransportIfMatches(transport)
            }
        }
    }

    fun submitZeppLogin(account: String, passwordChars: CharArray) {
        val opts = _options.value
        resetSession(UiState.Working(WorkingStage.SIGNING_IN))
        val gen = sessionGeneration
        val transport = transportFactory()
        activeTransport = transport

        activeJob = viewModelScope.launch {
            try {
                val fetcher = ZeppCloudKeyFetcher(transport)
                val devices = withContext(ioDispatcher) {
                    fetcher.fetchDevices(opts.zeppRegion, account, passwordChars)
                }
                if (gen != sessionGeneration) return@launch

                val ranked = VendorAuthKeyMatcher.rankForTarget(devices, targetMac)
                if (ranked.isEmpty()) {
                    emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.NO_DEVICES_FOUND))
                } else {
                    emitIfCurrent(gen, UiState.DevicesReady(ranked, AuthKeyProvider.ZEPP))
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (auth: VendorAuthException) {
                emitIfCurrent(gen, UiState.Error(auth.kind))
            } catch (_: Throwable) {
                emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE))
            } finally {
                VendorAuthKeySecurity.zeroChars(passwordChars)
                transport.clearCookies()
                if (activeTransport === transport) {
                    activeTransport = null
                }
            }
        }
    }

    override fun onCleared() {
        resetSession(UiState.Idle)
        super.onCleared()
    }

    private suspend fun handleXiaomiStepResult(
        gen: Long,
        fetcher: XiaomiCloudKeyFetcher,
        stepResult: XiaomiLoginStepResult,
        opts: SelectionOptions,
    ): Boolean = when (stepResult) {
        is XiaomiLoginStepResult.CaptchaRequired -> {
            pendingPassword = stepResult.pending
            emitIfCurrent(gen, UiState.CaptchaRequired(stepResult.imageBytes, ++requestCounter, stepResult.isRetry))
            true
        }

        is XiaomiLoginStepResult.TwoFactorRequired -> {
            pendingPassword = stepResult.pending
            emitIfCurrent(
                gen,
                UiState.TwoFactorRequired(
                    notificationUrl = stepResult.notificationUrl,
                    prefillCookies = stepResult.prefillCookies,
                    requestId = ++requestCounter,
                ),
            )
            true
        }

        is XiaomiLoginStepResult.Success -> {
            fetchXiaomiDevicesAndEmit(gen, fetcher, stepResult.session, opts)
            false
        }
    }

    private suspend fun fetchXiaomiDevicesAndEmit(
        gen: Long,
        fetcher: XiaomiCloudKeyFetcher,
        session: XiaomiAuthSession,
        opts: SelectionOptions,
    ) {
        emitIfCurrent(gen, UiState.Working(WorkingStage.FETCHING_DEVICES))
        if (gen == sessionGeneration && !inForeground) {
            _backgroundReturnEvents.tryEmit(BackgroundReturnNotice.ApprovedFetchingDevices)
        }
        val devices = withContext(ioDispatcher) {
            when (opts.provider) {
                AuthKeyProvider.MI_FITNESS -> fetcher.fetchMiFitnessDevices(session, opts.miFitnessRegion)
                AuthKeyProvider.MI_HOME -> fetcher.fetchMiHomeDevices(session, opts.miHomeRegion, targetMac)
                AuthKeyProvider.ZEPP -> emptyList()
            }
        }
        if (gen != sessionGeneration) return
        val ranked = VendorAuthKeyMatcher.rankForTarget(devices, targetMac)
        if (ranked.isEmpty()) {
            emitIfCurrent(gen, UiState.Error(VendorAuthException.ErrorKind.NO_DEVICES_FOUND))
            if (!inForeground) {
                _backgroundReturnEvents.tryEmit(
                    BackgroundReturnNotice.CompletedWithError(VendorAuthException.ErrorKind.NO_DEVICES_FOUND),
                )
            }
        } else {
            emitIfCurrent(gen, UiState.DevicesReady(ranked, opts.provider))
            if (!inForeground) {
                _backgroundReturnEvents.tryEmit(BackgroundReturnNotice.DevicesFound(ranked.size))
            }
        }
    }

    private fun isBackgroundReturnError(kind: VendorAuthException.ErrorKind): Boolean = when (kind) {
        VendorAuthException.ErrorKind.QR_EXPIRED,
        VendorAuthException.ErrorKind.QR_REFUSED,
        VendorAuthException.ErrorKind.RATE_LIMITED,
        VendorAuthException.ErrorKind.NETWORK_ERROR,
        VendorAuthException.ErrorKind.UNEXPECTED_RESPONSE,
        VendorAuthException.ErrorKind.NO_DEVICES_FOUND,
        -> true
        else -> false
    }

    private fun targetServiceFor(provider: AuthKeyProvider): XiaomiCloudKeyFetcher.TargetService? =
        when (provider) {
            AuthKeyProvider.MI_FITNESS -> XiaomiCloudKeyFetcher.TargetService.MI_FITNESS
            AuthKeyProvider.MI_HOME -> XiaomiCloudKeyFetcher.TargetService.MI_HOME
            AuthKeyProvider.ZEPP -> null
        }

    private fun emitIfCurrent(gen: Long, state: UiState) {
        if (gen == sessionGeneration) {
            _uiState.value = state
        }
    }

    private fun wipePendingAndTransportIfMatches(transport: VendorHttpTransport) {
        transport.clearCookies()
        if (activeTransport === transport) {
            pendingPassword?.wipe()
            pendingPassword = null
            activeTransport = null
            activeXiaomiService = null
        }
    }

    private fun resetSession(nextState: UiState) {
        sessionGeneration++
        activeJob?.cancel()
        activeJob = null
        pendingPassword?.wipe()
        pendingPassword = null
        activeTransport?.clearCookies()
        activeTransport = null
        activeXiaomiService = null
        _uiState.value = nextState
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeVendorAuthKeyFetchViewModel::class.java)
        const val RATE_LIMIT_COOLDOWN_MS: Long = 15L * 60_000L
    }
}
