package com.kei.pulse.data

import com.kei.pulse.model.AyaneoModes
import com.kei.pulse.model.CpuPolicyInfo
import com.kei.pulse.model.DeviceProfiles
import com.kei.pulse.model.FloorPlan
import com.kei.pulse.model.PerformanceProfile
import com.kei.pulse.model.PowerTargetMath
import com.kei.pulse.model.PowerTier
import com.kei.pulse.model.ProfileStateResolver
import com.kei.pulse.model.ProfileSource
import com.kei.pulse.model.SnapshotCaps
import com.kei.pulse.model.TunerState
import com.kei.pulse.model.VendorModeLimits
import com.kei.pulse.root.PerformanceCommandBuilder
import com.kei.pulse.root.RootCommandRunner
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.util.UUID

private data class StorageState(
    val storedProfiles: List<PerformanceProfile>,
    val deletedBundledProfileIds: Set<String>,
    val displayOrder: List<String>,
    val lastValues: Map<Int, Int>,
    val selectedProfileId: String?,
    val lastAppliedDisplayProfileId: String?,
)

private data class PartialStorageState(
    val storedProfiles: List<PerformanceProfile>,
    val deletedBundledProfileIds: Set<String>,
    val displayOrder: List<String>,
    val lastValues: Map<Int, Int>,
)

internal data class ImportedProfileMerge(
    val profiles: List<PerformanceProfile>,
    val restoredBundledProfileIds: Set<String>,
)

class PerformanceRepository(
    private val detector: CpuPolicyDetector,
    private val bundledProfileProvider: BundledProfileProvider,
    private val profileStorage: ProfileStorage,
    private val commandBuilder: PerformanceCommandBuilder,
    private val rootCommandRunner: RootCommandRunner,
    private val governorController: GovernorController,
    private val settingsStorage: SettingsStorage,
    private val gpuFloorController: GpuFloorController = GpuFloorController(),
    private val cpuFloorController: CpuFloorController = CpuFloorController(),
) {
    companion object {
        @Volatile
        private var processCachedPolicies: List<CpuPolicyInfo> = emptyList()

        /** Counts the applies of every repository in the process (the screens and the service each have one). */
        private val applyCount = java.util.concurrent.atomic.AtomicInteger()

        private const val TAG = "PulseFloor"
    }

    /**
     * The GPU floor pin the most recent apply through this repository left on the device. The watcher's
     * bound-session cap re-assert reads it so that holding a binding's caps every ~2 s ALSO holds the floor
     * that binding applied (the re-assert script widens `min_pwrlevel` like any apply).
     */
    @Volatile
    var lastGpuPin: FloorPlan.GpuPin = FloorPlan.GpuPin.None
        private set

    /** Did that apply raise a CPU floor? A game's own mode that did has to give it back when the game is left. */
    @Volatile
    var lastCpuFloorRaised: Boolean = false
        private set

    data class ApplyOutcome(
        val actualValues: Map<Int, Int>,
        val verificationPassed: Boolean,
        val commandOutput: String?,
    )

    private val liveRefreshToken = MutableStateFlow(0)

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeState(): Flow<TunerState> {
        val storageState = combine(
            profileStorage.profiles,
            profileStorage.deletedBundledProfileIds,
            profileStorage.displayOrder,
            profileStorage.lastValues,
        ) { storedProfiles, deletedBundledProfileIds, displayOrder, lastValues ->
            PartialStorageState(
                storedProfiles = storedProfiles,
                deletedBundledProfileIds = deletedBundledProfileIds,
                displayOrder = displayOrder,
                lastValues = lastValues,
            )
        }
        val completeStorageState = combine(
            storageState,
            profileStorage.selectedProfileId,
            profileStorage.lastAppliedDisplayProfileId,
        ) { partial, selectedProfileId, lastAppliedDisplayProfileId ->
            StorageState(
                storedProfiles = partial.storedProfiles,
                deletedBundledProfileIds = partial.deletedBundledProfileIds,
                displayOrder = partial.displayOrder,
                lastValues = partial.lastValues,
                selectedProfileId = selectedProfileId,
                lastAppliedDisplayProfileId = lastAppliedDisplayProfileId,
            )
        }
        return combine(
            liveRefreshToken,
            completeStorageState,
        ) { _, storage -> storage }
            .transformLatest { storage ->
                val cachedPolicies = processCachedPolicies
                val policies = if (cachedPolicies.isEmpty()) {
                    detector.detectPolicies().also { detectedPolicies ->
                        processCachedPolicies = detectedPolicies
                    }
                } else {
                    val liveValues = detector.readCurrentMaxValues(cachedPolicies)
                    cachedPolicies.map { policy ->
                        policy.copy(currentMaxFreq = liveValues[policy.id] ?: policy.currentMaxFreq)
                    }
                }
                val actualValues = policies.associate { it.id to it.currentMaxFreq }
                val defaultBundledProfiles = bundledProfileProvider.createProfiles(policies)
                val storedById = storage.storedProfiles.associateBy { it.id }
                val knownBundledIds = defaultBundledProfiles.map { it.id }.toSet()
                val bundledProfiles = defaultBundledProfiles.mapIndexed { index, profile ->
                    if (profile.id in storage.deletedBundledProfileIds) {
                        null
                    } else {
                        val stored = storedById[profile.id]
                        if (stored != null) {
                            profile.copy(
                                name = stored.name,
                                maxFrequencies = stored.maxFrequencies,
                                order = stored.order,
                                isEditable = true,
                                isDeletable = true,
                            )
                        } else {
                            profile.copy(
                                order = index,
                                isEditable = true,
                                isDeletable = true,
                            )
                        }
                    }
                }.filterNotNull()
                val userProfiles = storage.storedProfiles
                    .filter { it.source == ProfileSource.USER && it.id !in knownBundledIds }
                val orderedRealProfiles = applyDisplayOrder(
                    profiles = bundledProfiles + userProfiles,
                    orderedIds = storage.displayOrder,
                )
                val defaultValues = policies.associate { it.id to it.currentMaxFreq }
                val stockProfile = ProfileStateResolver.buildStockProfile(policies)
                emit(
                    ProfileStateResolver.resolve(
                        TunerState(
                            isLoading = false,
                            isPServerAvailable = rootCommandRunner.isAvailable,
                            policies = policies,
                            actualValues = actualValues,
                            currentValues = mergeValues(policies, defaultValues, storage.lastValues),
                            bundledProfiles = orderedRealProfiles.filter { it.source == ProfileSource.BUNDLED },
                            userProfiles = orderedRealProfiles.filter { it.source == ProfileSource.USER },
                            selectedProfileId = storage.selectedProfileId?.takeIf { id ->
                                orderedRealProfiles.any { it.id == id }
                            },
                            lastAppliedDisplayProfileId = storage.lastAppliedDisplayProfileId,
                            displayProfiles = ProfileStateResolver.buildDisplayProfiles(
                                realProfiles = orderedRealProfiles,
                                stockProfile = stockProfile,
                                orderedIds = storage.displayOrder,
                            ),
                        ),
                    ),
                )
            }
            .flowOn(Dispatchers.IO)
    }

    suspend fun applyTier(tier: PowerTier): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val policies = resolvePolicies()
        if (policies.isEmpty()) {
            return Result.failure(IllegalStateException("No CPU clusters found"))
        }
        // The flags still describe what is on the device: callers clear them after this apply.
        val dropsFloor = FloorPlan.tierDropsCpuFloor(ambientFloors().held)
        return applyValues(
            policies = policies,
            selectedValues = tierFrequencies(tier, policies),
            isReset = tier == PowerTier.MAX,
            appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
            // A preset is governed by the tier: it RELEASES the GPU lock/floor and the CPU floor
            // (TierTransition.afterPreset). Ambient callers persist the cleared flags to match.
            floors = FloorPlan.Apply.Release,
            fullSpeed = tier == PowerTier.MAX,
        ).onSuccess {
            // The apply lowers only the prime's min (Max: every one), so a CPU floor stayed on under a tier that shows none.
            if (dropsFloor) withContext(Dispatchers.IO) { cpuFloorController.dropFloor(policies) }
            // Re-assert the preset's smart-default governor (the vendor daemon resets governors,
            // like the GPU min_pwrlevel stomp). Governors respect scaling_max_freq, so the caps
            // just applied still hold. CUSTOM has no default and is handled by its callers.
            DeviceProfiles.forSoc(socModel()).governorLabel(tier)?.let { label ->
                GovernorController.OPTIONS.firstOrNull { it.label == label }?.let { option ->
                    governorController.setGovernor(policies, option)
                }
            }
        }
    }

    /**
     * Re-apply the frequency map the user last configured in Custom mode. Used when the tile
     * (or the app) switches back to Custom, so it restores the user's own setup instead of
     * leaving whatever preset was last cycled through. Fails when no Custom setup is saved yet.
     */
    suspend fun restoreCustomValues(): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val policies = resolvePolicies()
        if (policies.isEmpty()) {
            return Result.failure(IllegalStateException("No CPU clusters found"))
        }
        val saved = profileStorage.customValues.first()
            .filterKeys { policyId -> policies.any { it.id == policyId } }
        if (saved.isEmpty()) {
            return Result.failure(IllegalStateException("No saved Custom configuration"))
        }
        // "Prime boost limited" is one step below the prime's top clock, unless a Power Target already sets the CPU. The tile,
        // Quick Access and a game's end hand Custom back through here and left it out (2026-12-26). It's kept out of the
        // saved limits, or switching it off would have nothing to go back to.
        val tuning = settingsStorage.customTuning.first()
        val prime = policies.filterNot { it.isGpu }.maxByOrNull { it.selectableMaxFreq }
            ?.takeIf { tuning.primeCoreBoostLimited && !tuning.powerTargetEnabled }
        val values = if (prime == null) {
            saved
        } else {
            val step = prime.supportedFrequencies.let { it.getOrNull(it.size - 2) } ?: prime.selectableMaxFreq
            saved + (prime.id to minOf(step, saved[prime.id] ?: step))
        }
        return applyValues(
            policies = policies,
            selectedValues = values,
            isReset = false,
            appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
            persistAsCustom = values == saved,
            // Switching INTO Custom: the floors to pin are the SAVED Custom ones — the live flags still
            // describe the outgoing tier (a preset cleared them). This is what makes a per-app Custom
            // binding, the QS tile and the Quick Access bar behave like the in-app Custom restore. The outgoing tier
            // released the CPU floor, so it is raised again like after a reboot (it was only shown as set).
            floors = customFloors(afterReboot = true),
        )
    }

    /** Whether the device's root channel is there (cheap: no command is run). */
    val isRootAvailable: Boolean get() = rootCommandRunner.isAvailable

    /**
     * Apply [tier] device-wide the way the main app does: a preset through [applyTier] (its caps, reset semantics and
     * smart-default governor), Custom through the saved Custom map plus the governor saved for Custom. The Quick Access
     * bar, the Quick Settings tile and a game exit all land here.
     */
    suspend fun applyAmbientTier(tier: PowerTier): Result<ApplyOutcome> {
        if (tier != PowerTier.CUSTOM) return applyTier(tier)
        return restoreCustomValues().onSuccess {
            settingsStorage.customTuning.first().governorLabel?.let { label ->
                GovernorController.OPTIONS.firstOrNull { it.label == label }?.let { option ->
                    governorController.setGovernor(resolvePolicies(), option)
                }
            }
        }
    }

    /** False = the user never set anything up in Custom, so there is nothing to restore. */
    suspend fun hasSavedCustom(): Boolean = profileStorage.customValues.first().isNotEmpty()

    /** Is PULSE's read-only lock on any CPU limit file right now ([com.kei.pulse.model.StockBinding.lockedByPulse])? No root call. */
    suspend fun holdsCpuLock(): Boolean {
        val paths = resolvePolicies().filterNot { it.isGpu }.flatMap { listOf(it.scalingMaxPath, "${it.policyPath}/scaling_min_freq") }
        return withContext(Dispatchers.IO) {
            com.kei.pulse.model.StockBinding.lockedByPulse(
                paths.map { path -> runCatching { android.system.Os.stat(path).st_mode }.getOrNull() },
            )
        }
    }

    /** Every domain's full clock: what AutoTDP leaves the device at between games. */
    fun openClocks(): Map<Int, Int> = resolvePolicies().associate { it.id to it.selectableMaxFreq }

    /**
     * What "the system's own clocks" means here: [openClocks], except where the vendor keeps its own performance modes
     * (AYANEO, [com.kei.pulse.model.DeviceProfile.followsVendorModes]) — there the CPU caps of its CURRENT mode (GPU open).
     */
    suspend fun stockClocks(): Map<Int, Int> {
        val open = openClocks()
        val caps = readVendorMode()?.let { AyaneoModes.cpuCaps(it, resolvePolicies()) } ?: return open
        return open + caps
    }

    /** AYANEO's current performance mode ([AyaneoModes]); null off that row, without root, or when the file can't be read. */
    suspend fun readVendorMode(): AyaneoModes.Mode? {
        if (!DeviceProfiles.forSoc(socModel()).followsVendorModes || !rootCommandRunner.isAvailable) return null
        return withContext(Dispatchers.IO) {
            AyaneoModes.parse(com.kei.pulse.root.RootSupport.runRootCommand(AyaneoModes.READ_COMMAND))
        }
    }

    /**
     * Hand [values] back to the system: written WRITABLE (644, CPU mins released) — the reset semantics — so the vendor's
     * own modes can change them again. PULSE's usual read-only lock (444) cannot be written through even as root.
     */
    suspend fun applyHandBack(
        values: Map<Int, Int>,
        floors: FloorPlan.Apply,
        appliedDisplayProfileId: String = ProfileStateResolver.MANUAL_PROFILE_ID,
    ): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) return Result.failure(IllegalStateException("PServer not available"))
        val policies = resolvePolicies()
        if (policies.isEmpty()) return Result.failure(IllegalStateException("No CPU clusters found"))
        return applyValues(
            policies = policies,
            selectedValues = values.filterKeys { id -> policies.any { it.id == id } },
            isReset = true,
            appliedDisplayProfileId = appliedDisplayProfileId,
            floors = floors,
        )
    }

    /**
     * Hand the manual caps and floors back so AutoTDP starts from the system's own clocks ([stockClocks]: open, or the
     * vendor mode's caps on AYANEO) — the main app's AutoTDP switch and the tile.
     */
    suspend fun releaseForAutoTdp(): Result<ApplyOutcome> =
        applyHandBack(stockClocks(), FloorPlan.Apply.Release).onSuccess { applyStockGovernor() }

    /** The system's own CPU governor ([com.kei.pulse.model.VendorStock.handBackGovernor]); [captured] = the pre-game one, if any. */
    suspend fun stockGovernor(captured: String? = null): String? {
        val cpu = resolvePolicies().firstOrNull { !it.isGpu } ?: return null
        val mode = readVendorMode()
        return withContext(Dispatchers.IO) {
            val available = governorController.availableGovernors(cpu)
            com.kei.pulse.model.VendorStock.handBackGovernor(
                available = available,
                vendorOwnsModes = DeviceProfiles.forSoc(socModel()).followsVendorModes,
                modeGovernor = mode?.let { AyaneoModes.governor(it, available) },
                captured = captured,
            )
        }
    }

    /** Put [stockGovernor] on every cluster: a tier's governor used to outlive the tier. False = nothing known to write. */
    suspend fun applyStockGovernor(captured: String? = null): Boolean {
        val governor = stockGovernor(captured) ?: return false
        val policies = resolvePolicies()
        return withContext(Dispatchers.IO) { governorController.setGovernorRaw(policies, governor) }
    }

    /** The min-side controls of the user's saved Custom setup — the source of truth outside the ViewModel. */
    suspend fun customFloors(afterReboot: Boolean = false): FloorPlan.Apply =
        FloorPlan.Apply.Hold(FloorPlan.Held.of(settingsStorage.customTuning.first()), afterReboot = afterReboot)

    /**
     * The min-side controls in force for the AMBIENT (out-of-game) state, from the persisted flags — what a
     * hand-back (game exit, wake, boot, the tile dialog) must leave on the device. Nothing is held while
     * AutoTDP is the global default (see [FloorPlan.ambientHeld]).
     */
    suspend fun ambientFloors(afterReboot: Boolean = false): FloorPlan.Apply.Hold {
        val s = settingsStorage.settings.first()
        return FloorPlan.Apply.Hold(
            FloorPlan.ambientHeld(s.gpuLocked, s.gpuFloorPercent, s.cpuFloorPercent, s.autoTdpDefaultEnabled),
            afterReboot = afterReboot,
        )
    }

    /**
     * Cap the GPU at [freqKhz] (snapped to a supported level) while PRESERVING the saved Custom CPU values —
     * the Quick Access bar's GPU-cap stepper. A partial persistAsCustom map would REPLACE the whole saved
     * Custom map (silent CPU-values loss), so this merges: the saved Custom values (falling back to the live
     * device values when nothing is saved yet) + the new GPU entry, applied and re-persisted as the full map.
     */
    suspend fun applyGpuCap(freqKhz: Int): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val policies = resolvePolicies()
        val gpu = policies.firstOrNull { it.isGpu }
            ?: return Result.failure(IllegalStateException("No GPU policy found"))
        val target = gpu.supportedFrequencies.minByOrNull { kotlin.math.abs(it - freqKhz) }
            ?: gpu.selectableMaxFreq
        val saved = profileStorage.customValues.first()
            .filterKeys { policyId -> policies.any { it.id == policyId } }
        val base = saved.ifEmpty { detector.readCurrentMaxValues(policies) }
        return applyValues(
            policies = policies,
            selectedValues = base + (gpu.id to target),
            isReset = false,
            appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
            persistAsCustom = true,
            floors = customFloors(), // a GPU-cap step is a Custom edit: the lock/floor follows the new cap
        )
    }

    private fun resolvePolicies(): List<CpuPolicyInfo> {
        return if (processCachedPolicies.isNotEmpty()) {
            val liveValues = detector.readCurrentMaxValues(processCachedPolicies)
            processCachedPolicies.map { p -> p.copy(currentMaxFreq = liveValues[p.id] ?: p.currentMaxFreq) }
        } else {
            detector.detectPolicies().also { processCachedPolicies = it }
        }
    }

    /** Live per-policy max values (kHz), for snapshotting state before a per-app switch. */
    suspend fun readCurrentValues(): Map<Int, Int> {
        val policies = resolvePolicies()
        return policies.associate { it.id to it.currentMaxFreq }
    }

    /**
     * The live per-policy caps for a PRE-GAME snapshot, a heat-throttle reading corrected against the caps PULSE set
     * ([SnapshotCaps]): the last applied map, plus [ambientTier]'s own caps ([SnapshotCaps.ambientTier]; null for
     * Custom or an unknown label). A raw read recorded the thermal limit as the user's cap (2026-11-23).
     */
    suspend fun readSnapshotValues(ambientTier: PowerTier?): SnapshotCaps.Result {
        val policies = resolvePolicies()
        val cpuMax = cpuHardwareMax(policies)
        val tierCaps = ambientTier?.let { tierFrequencies(it, policies) }
        return SnapshotCaps.sanitize(
            captured = policies.associate { it.id to it.currentMaxFreq },
            cpuMax = cpuMax,
            intents = SnapshotCaps.captureIntents(profileStorage.lastValues.first(), cpuMax, tierCaps),
        )
    }

    /**
     * The live caps right after a binding's apply (the per-app cap hold's capture), a throttle reading corrected
     * against the map that apply just wrote — a hot chip read under a Max binding was held as a session cap.
     */
    suspend fun readAppliedValues(): SnapshotCaps.Result {
        val policies = resolvePolicies()
        val cpuMax = cpuHardwareMax(policies)
        return SnapshotCaps.sanitize(
            captured = policies.associate { it.id to it.currentMaxFreq },
            cpuMax = cpuMax,
            intents = SnapshotCaps.captureIntents(profileStorage.lastValues.first(), cpuMax, tierCaps = null),
        )
    }

    /**
     * A STORED snapshot's caps healed at exit against [ambientTier]'s own caps — for a snapshot an older build took on
     * a hot chip (it carries the throttle). Null tier (Custom / unknown) = the values as stored.
     */
    fun healSnapshotValues(values: Map<Int, Int>, ambientTier: PowerTier?): SnapshotCaps.Result {
        if (ambientTier == null) return SnapshotCaps.Result(values, emptyMap())
        val policies = resolvePolicies()
        return SnapshotCaps.sanitize(values, cpuHardwareMax(policies), listOf(tierFrequencies(ambientTier, policies)))
    }

    private fun cpuHardwareMax(policies: List<CpuPolicyInfo>): Map<Int, Int> =
        VendorModeLimits.hardwareMax(policies, DeviceProfiles.forSoc(socModel()).vendorModeLowersLimits)

    /** Detected CPU+GPU policies (process-cached), e.g. for the overlay telemetry feed. */
    fun currentPolicies(): List<CpuPolicyInfo> = resolvePolicies()

    /** Friendly SoC model string for display (e.g. overlay header); null if undetected. */
    fun socModel(): String? = bundledProfileProvider.currentSocModel()

    /** Applies a display profile (saved profile or Stock) by id — the tile/per-app entry point. */
    suspend fun applyDisplayProfileById(profileId: String): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val state = observeState().first()
        val profile = state.displayProfiles.firstOrNull { it.id == profileId }
            ?: return Result.failure(IllegalStateException("Profile is unavailable"))
        return applyValues(
            policies = state.policies,
            selectedValues = profile.maxFrequencies,
            isReset = profileId == ProfileStateResolver.STOCK_PROFILE_ID,
            appliedDisplayProfileId = profileId,
            floors = FloorPlan.Apply.Release, // a per-app profile / Stock: session- or hand-back-scoped
        )
    }

    /**
     * DEV A/B only (`stock=vendor`, [com.kei.pulse.model.VendorStock]): every clock back through the Stock profile —
     * uncapped, the CPU nodes handed back writable to the vendor — WITHOUT recording it as the user's last apply. The
     * run's end puts the user's own state back, and a persisted stock map would read as their intent at the next
     * snapshot ([SnapshotCaps.captureIntents]).
     */
    suspend fun applyStockTransient(): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val state = observeState().first()
        val stock = state.displayProfiles.firstOrNull { it.id == ProfileStateResolver.STOCK_PROFILE_ID }
            ?: return Result.failure(IllegalStateException("Stock profile is unavailable"))
        return applyValuesInternal(
            policies = state.policies,
            selectedValues = stock.maxFrequencies,
            isReset = true,
            appliedDisplayProfileId = ProfileStateResolver.STOCK_PROFILE_ID,
            persistNormalState = false,
            floors = FloorPlan.Apply.Release,
        )
    }

    /**
     * Re-applies a raw frequency snapshot, e.g. restoring pre-launch state after a per-app switch. [floors]
     * is what the device must hold afterwards — a game-exit restore passes [ambientFloors] so the user's
     * GPU floor comes back with the caps (GitHub #24: it used to stay at the slowest level).
     */
    suspend fun applyRawValues(
        values: Map<Int, Int>,
        appliedDisplayProfileId: String?,
        floors: FloorPlan.Apply,
    ): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val policies = resolvePolicies()
        if (policies.isEmpty()) {
            return Result.failure(IllegalStateException("No CPU clusters found"))
        }
        val filtered = values.filterKeys { id -> policies.any { it.id == id } }
        if (filtered.isEmpty()) {
            return Result.failure(IllegalStateException("No stored values match detected policies"))
        }
        return applyValues(
            policies = policies,
            selectedValues = filtered,
            isReset = appliedDisplayProfileId == ProfileStateResolver.STOCK_PROFILE_ID,
            appliedDisplayProfileId = appliedDisplayProfileId,
            floors = floors,
        )
    }

    private fun tierFrequencies(tier: PowerTier, policies: List<CpuPolicyInfo>): Map<Int, Int> {
        val powerSaving = tier == PowerTier.POWER_SAVING
        val primePolicyId = policies.filterNot { it.isGpu }.sortedBy { it.id }.lastOrNull()?.id
        return policies.associate { policy ->
            val factor = when {
                policy.isGpu && !powerSaving -> 1.0
                policy.isGpu -> tier.gpuFactor
                else -> tier.cpuFactor
            }
            val target = (policy.selectableMaxFreq * factor).toInt()
            var snapped = policy.supportedFrequencies.minByOrNull { kotlin.math.abs(it - target) }
                ?: policy.selectableMaxFreq
            if (powerSaving && !policy.isGpu && policy.id == primePolicyId) {
                val freqs = policy.supportedFrequencies
                snapped = minOf(snapped, freqs.getOrNull(freqs.size - 2) ?: freqs.last())
            }
            policy.id to snapped
        }
    }

    /**
     * THE apply choke point. [floors] has NO default on purpose — every caller must say what the min side
     * owes after the apply ([FloorPlan.Apply]); see [FloorPlan] for why a forgotten re-pin is a field bug.
     * [fullSpeed] = this is AAA / Max or a 100 % Power Target, not a hand-back to stock ([VendorModeLimits.locksCpu]).
     */
    suspend fun applyValues(
        policies: List<CpuPolicyInfo>,
        selectedValues: Map<Int, Int>,
        isReset: Boolean,
        appliedDisplayProfileId: String?,
        persistAsCustom: Boolean = false,
        floors: FloorPlan.Apply,
        fullSpeed: Boolean = false,
    ): Result<ApplyOutcome> {
        return applyValuesInternal(
            policies = policies,
            selectedValues = selectedValues,
            isReset = isReset,
            appliedDisplayProfileId = appliedDisplayProfileId,
            persistNormalState = true,
            persistAsCustom = persistAsCustom,
            floors = floors,
            fullSpeed = fullSpeed,
        )
    }

    /**
     * Custom's Power Target, from the slider and from Quick Access: every limit at [percent] of its top. 100 % hands the clocks
     * back, but like AAA / Max it means full speed: where the maker's mode then lowers the limits
     * ([com.kei.pulse.model.DeviceProfile.fullSpeedLocksCpu]) it ran slower than 98 % (Duo, 2026-12-26).
     */
    suspend fun applyPowerTarget(
        policies: List<CpuPolicyInfo>,
        percent: Int,
        cpuOnly: Boolean,
        floors: FloorPlan.Apply,
    ): Result<ApplyOutcome> = applyValues(
        policies = policies,
        selectedValues = PowerTargetMath.capsForPercent(policies, percent, cpuOnly),
        isReset = percent >= 100,
        appliedDisplayProfileId = ProfileStateResolver.MANUAL_PROFILE_ID,
        persistAsCustom = true,
        floors = floors,
        fullSpeed = percent >= 100,
    )

    /**
     * Pin the floors with NO cap apply — for a hand-back that had nothing to re-apply (a session that
     * captured no clock snapshot). The GPU floor is clamped to the LIVE ceiling. With none set it still checks that the
     * session's release left the GPU free to slow down ([FloorPlan.settleMinLevel]).
     */
    suspend fun reassertFloors(floors: FloorPlan.Apply.Hold) {
        if (!rootCommandRunner.isAvailable) return
        val policies = resolvePolicies()
        val gpu = policies.firstOrNull { it.isGpu }
        val live = withContext(Dispatchers.IO) {
            if (gpu != null) detector.readCurrentMaxValues(listOf(gpu)) else emptyMap()
        }
        val gpuPin = gpuPinFor(policies, live, floors)
        runCatching {
            withContext(Dispatchers.IO) {
                when (gpuPin) {
                    is FloorPlan.GpuPin.Floor -> gpuFloorController.setFloorLevel(gpu!!.policyPath, gpuPin.level)
                    FloorPlan.GpuPin.LockToCap -> gpuFloorController.lockToCurrentCap(gpu!!.policyPath)
                    FloorPlan.GpuPin.None -> Unit
                }
            }
        }.onFailure { PulseLog.e(TAG, "floor reassert failed", it) }
        lastGpuPin = gpuPin
        // No apply ran, so nothing says the CPU floor survived — treat it like a reboot and re-raise it.
        settleFloors(policies, live, isReset = false, floors = floors.copy(afterReboot = true), gpuPin = gpuPin, source = "reassert")
    }

    /**
     * Restore-verify half of the floor contract: does the GPU floor read what [floors] says it must? Returns
     * a compact miss ("gpuFloor:13!=8") or null when it matches or cannot be checked. Costs root reads ONLY
     * when a GPU lock/floor is actually set — a user with neither pays nothing.
     */
    suspend fun gpuFloorMiss(floors: FloorPlan.Apply.Hold): String? {
        val held = floors.held
        if (!held.gpuLocked && held.gpuFloorPercent <= 0) return null
        if (!rootCommandRunner.isAvailable) return null
        val gpu = resolvePolicies().firstOrNull { it.isGpu } ?: return null
        return withContext(Dispatchers.IO) {
            val capLevel = detector.readCurrentMaxValues(listOf(gpu))[gpu.id]?.let { FloorPlan.levelForFreq(gpu, it) }
            val want = FloorPlan.expectedMinLevel(FloorPlan.gpuPin(held, gpu, capLevel), gpu, capLevel)
            val got = gpuFloorController.readMinLevel(gpu.policyPath)
            if (want != null && got != null && got != want) "gpuFloor:$got!=$want" else null
        }
    }

    /**
     * The post-apply half of the floor contract. The GPU floor itself was written INSIDE the apply script
     * ([PerformanceCommandBuilder.buildApplyScript]'s `gpuPin`), so what is left here is (1) reading the node
     * back — a pin that did not stick is logged as an error, never assumed — and (2) the CPU floor, which only
     * a reset apply or a reboot actually loses. Costs one GPU read per apply; writes only when that read is wrong
     * ([FloorPlan.settleMinLevel]) or a CPU floor is owed. Never throws: a failed check must not fail a successful cap apply.
     */
    private suspend fun settleFloors(
        policies: List<CpuPolicyInfo>,
        applied: Map<Int, Int>,
        isReset: Boolean,
        floors: FloorPlan.Apply,
        gpuPin: FloorPlan.GpuPin,
        source: String,
    ) {
        lastCpuFloorRaised = false
        val hold = floors as? FloorPlan.Apply.Hold
        runCatching {
            withContext(Dispatchers.IO) {
                val parts = mutableListOf<String>()
                val gpu = policies.firstOrNull { it.isGpu }
                if (gpu != null && gpu.id in applied) {
                    val capLevel = applied[gpu.id]?.let { FloorPlan.levelForFreq(gpu, it) }
                    val want = FloorPlan.expectedMinLevel(gpuPin, gpu, capLevel)
                    val first = gpuFloorController.readMinLevel(gpu.policyPath)
                    val got = if (want == null || first == null || first == want) first else {
                        FloorPlan.settleMinLevel(
                            want,
                            read = { gpuFloorController.readMinLevel(gpu.policyPath) },
                            write = { gpuFloorController.setFloorLevel(gpu.policyPath, it) },
                        ).also { PulseLog.w(TAG, "GPU floor was $first after the $source (a vendor boost), wrote $want, now $it") }
                    }
                    val ok = want == null || got == null || got == want
                    if (gpuPin != FloorPlan.GpuPin.None) {
                        parts += "gpu=${if (gpuPin is FloorPlan.GpuPin.Floor) "floor" else "lock"} want=${want ?: "?"} got=${got ?: "?"} ok=$ok"
                    }
                    if (!ok) PulseLog.e(TAG, "GPU floor did not stick ($source): want=$want got=$got")
                }
                if (hold != null && hold.held.any && FloorPlan.cpuFloorOwed(hold.held, isReset, hold.afterReboot)) {
                    cpuFloorController.setFloor(policies, hold.held.cpuFloorPercent)
                    lastCpuFloorRaised = true
                    parts += "cpuFloor=${hold.held.cpuFloorPercent}%"
                }
                if (parts.isNotEmpty()) PulseLog.i(TAG, "pin ($source) ${parts.joinToString(" ")}")
            }
        }.onFailure { PulseLog.e(TAG, "floor check failed ($source)", it) }
    }

    /** The GPU pin [floors] owes for an apply that writes [applied] — None unless the apply writes the GPU. */
    private fun gpuPinFor(policies: List<CpuPolicyInfo>, applied: Map<Int, Int>, floors: FloorPlan.Apply): FloorPlan.GpuPin {
        val hold = floors as? FloorPlan.Apply.Hold ?: return FloorPlan.GpuPin.None
        val gpu = policies.firstOrNull { it.isGpu } ?: return FloorPlan.GpuPin.None
        val capLevel = applied[gpu.id]?.let { FloorPlan.levelForFreq(gpu, it) } ?: return FloorPlan.GpuPin.None
        return FloorPlan.gpuPin(hold.held, gpu, capLevel)
    }

    private suspend fun applyValuesInternal(
        policies: List<CpuPolicyInfo>,
        selectedValues: Map<Int, Int>,
        isReset: Boolean,
        appliedDisplayProfileId: String?,
        persistNormalState: Boolean,
        persistAsCustom: Boolean = false,
        floors: FloorPlan.Apply,
        fullSpeed: Boolean = false,
    ): Result<ApplyOutcome> {
        val filtered = selectedValues.filterKeys { policyId -> policies.any { it.id == policyId } }
        // Hold a CPU cap against the vendor perflock: lower the PRIME cluster's scaling_min (and 444-lock it)
        // BEFORE writing its max, or the daemon floors the prime's min and the kernel clamps a lower max back
        // up — the prime cap silently won't bite (e.g. a 69% Power Target reads back at 4.2 GHz). PRIME ONLY:
        // touching the perf cluster's min wakes the HAL and stomps perf's max. On a reset (Max/Stock) hand
        // every CPU min back writable (644) to clear stale locks. Mirrors AutoTDP's apply/release path.
        val cpuPolicies = policies.filterNot { it.isGpu }
        val lowerMinPolicyIds = if (isReset) {
            cpuPolicies.map { it.id }.toSet()
        } else {
            setOfNotNull(cpuPolicies.maxByOrNull { it.selectableMaxFreq }?.id)
        }
        // THE FLOOR CONTRACT: the script widens the GPU floor to set the ceiling, then re-pins whatever the
        // caller says must still hold — in the same script (see FloorPlan / the builder's gpuPin).
        val gpuPin = gpuPinFor(policies, filtered, floors)
        val device = DeviceProfiles.forSoc(socModel())
        val lockCpu = VendorModeLimits.locksCpu(isReset, fullSpeed, device.fullSpeedLocksCpu)
        val script = commandBuilder.buildApplyScript(policies, filtered, isReset, lowerMinPolicyIds, gpuPin, lockCpuMax = lockCpu)
        val apply = applyCount.incrementAndGet()
        return rootCommandRunner.executeScript(script).mapCatching { output ->
            // Only an apply that WROTE the GPU changed its floor; a CPU-only map left min_pwrlevel alone.
            if (policies.any { it.isGpu && it.id in filtered }) lastGpuPin = gpuPin
            if (persistNormalState) {
                profileStorage.persistLastValues(filtered)
                profileStorage.persistLastAppliedDisplayProfile(appliedDisplayProfileId)
            }
            // Snapshot the user's Custom setup so cycling away to a preset and back restores it.
            if (persistAsCustom) {
                profileStorage.persistCustomValues(filtered)
            }
            // After the saves, so an apply overtaken meanwhile can't save over the newer one; before the floors, which the
            // script widens again.
            if (device.vendorModeLowersLimits) settleLimits(policies, filtered, script, cpuLeftOpen = !lockCpu, apply = apply)
            // Read the pinned floor back, and re-raise the CPU floor if this apply (a reset) handed it back.
            settleFloors(policies, filtered, isReset, floors, gpuPin, source = "apply")
            val actualValues = detector.readCurrentMaxValues(policies)
            refreshLiveValues()
            ApplyOutcome(
                actualValues = actualValues,
                verificationPassed = filtered.all { (policyId, requestedValue) ->
                    val policy = policies.firstOrNull { it.id == policyId } ?: return@all false
                    val actualValue = actualValues[policyId] ?: return@all false
                    ProfileStateResolver.isPolicyValueSatisfied(
                        policy = policy,
                        requestedValue = requestedValue,
                        actualValue = actualValue,
                    )
                },
                commandOutput = output,
            )
        }
    }

    /**
     * Duo Lite Plus only: its maker's mode may have got its own limits in while the apply [script] had the files open, and the
     * lock closed on those ([VendorModeLimits]).
     */
    private suspend fun settleLimits(
        policies: List<CpuPolicyInfo>,
        written: Map<Int, Int>,
        script: String,
        cpuLeftOpen: Boolean,
        apply: Int,
    ) = withContext(Dispatchers.IO) {
        val settled = VendorModeLimits.settle(
            written = VendorModeLimits.landed(policies, written),
            cpuLeftOpen = cpuLeftOpen,
            superseded = { applyCount.get() != apply },
            read = { detector.readCurrentMaxValues(policies) },
            writeAgain = { rootCommandRunner.executeScript(script).isSuccess },
        )
        if (settled.rewrites > 0) {
            PulseLog.w(
                "PulseReassert",
                "limits below what PULSE wrote (the maker's mode, or heat), written again: " +
                    settled.lowered.entries.joinToString(" ") { (id, p) -> "$id:${p.first}->${settled.readings[id]} (want ${p.second})" },
            )
        }
    }

    suspend fun applySleepProfile(profileId: String): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val state = observeState().first()
        if (state.policies.isEmpty()) {
            return Result.failure(IllegalStateException("No CPU clusters found"))
        }
        val sleepProfile = state.displayProfiles.firstOrNull { profile -> profile.id == profileId }
            ?: return Result.failure(IllegalStateException("Sleep profile is unavailable"))
        // A hot chip reads its thermal limit here: save the clock PULSE set, or the wake would lock the heat in as a cap.
        val currentValues = readAppliedValues().values
        // A second screen-off with no wake restore in between must not record the sleep caps as the clocks to restore.
        val pending = profileStorage.sleepRestoreValues.first()
        if (com.kei.pulse.model.SleepSnapshotPlan.capture(pending, currentValues, sleepProfile.maxFrequencies)) {
            profileStorage.persistSleepRestoreState(
                values = currentValues,
                profileId = state.activeDisplayProfileId ?: state.lastAppliedDisplayProfileId,
            )
        }
        return applyValuesInternal(
            policies = state.policies,
            selectedValues = sleepProfile.maxFrequencies,
            isReset = sleepProfile.id == ProfileStateResolver.STOCK_PROFILE_ID,
            appliedDisplayProfileId = sleepProfile.id,
            persistNormalState = false,
            floors = FloorPlan.Apply.Release, // asleep: nothing to hold; the wake restore puts floors back
        )
    }

    /**
     * [floors]: what the wake hand-back must leave pinned (the caller knows whether a game is bound). Success(null) =
     * nothing to put back: unlocking follows the screen coming on, which already did it.
     */
    suspend fun restorePreSleepState(floors: FloorPlan.Apply): Result<ApplyOutcome?> {
        val restoreValues = profileStorage.sleepRestoreValues.first()
        if (restoreValues.isEmpty()) return Result.success(null)
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val policies = detector.detectPolicies()
        if (policies.isEmpty()) {
            return Result.failure(IllegalStateException("No CPU clusters found"))
        }
        val restoreProfileId = profileStorage.sleepRestoreDisplayProfileId.first()
        val filteredValues = restoreValues.filterKeys { policyId ->
            policies.any { it.id == policyId }
        }
        if (filteredValues.isEmpty()) {
            return Result.failure(IllegalStateException("No stored values match detected policies"))
        }
        return applyValuesInternal(
            policies = policies,
            selectedValues = filteredValues,
            isReset = restoreProfileId == ProfileStateResolver.STOCK_PROFILE_ID,
            appliedDisplayProfileId = restoreProfileId,
            persistNormalState = true,
            floors = floors,
        ).onSuccess {
            profileStorage.persistSelectedProfile(
                restoreProfileId?.takeUnless { id ->
                    id == ProfileStateResolver.STOCK_PROFILE_ID || id == ProfileStateResolver.MANUAL_PROFILE_ID
                },
            )
            profileStorage.clearSleepRestoreState()
        }
    }

    /**
     * Master off hands the device back to stock, so a pre-sleep snapshot still pending (a wake restore that failed)
     * is obsolete: kept, the next sleep would keep it ([com.kei.pulse.model.SleepSnapshotPlan]) and the wake after
     * turning PULSE back on would put pre-master-off clocks back.
     */
    suspend fun clearSleepRestoreState() = profileStorage.clearSleepRestoreState()

    suspend fun applyPersistedLastValuesOnBoot(): Result<ApplyOutcome> {
        if (!rootCommandRunner.isAvailable) {
            return Result.failure(IllegalStateException("PServer not available"))
        }
        val policies = detector.detectPolicies()
        if (policies.isEmpty()) {
            return Result.failure(IllegalStateException("No CPU clusters found"))
        }
        val persistedValues = profileStorage.lastValues.first()
        if (persistedValues.isEmpty()) {
            return Result.failure(IllegalStateException("No stored values to apply"))
        }
        val lastAppliedDisplayProfileId = profileStorage.lastAppliedDisplayProfileId.first()
        if (lastAppliedDisplayProfileId == ProfileStateResolver.STOCK_PROFILE_ID) {
            return Result.failure(IllegalStateException("Boot apply skipped: stock is active"))
        }
        val filteredValues = persistedValues.filterKeys { policyId ->
            policies.any { it.id == policyId }
        }
        if (filteredValues.isEmpty()) {
            return Result.failure(IllegalStateException("No stored values match detected policies"))
        }
        return applyValues(
            policies = policies,
            selectedValues = filteredValues,
            isReset = false,
            appliedDisplayProfileId = lastAppliedDisplayProfileId,
            // A reboot loses every floor; re-pin what the persisted flags say is set so the device matches
            // the chips the UI will show (GitHub #26's class, at boot).
            floors = ambientFloors(afterReboot = true),
        )
    }

    suspend fun cycleTileProfile(): Result<PerformanceProfile> {
        val state = observeState().first()
        if (!state.isPServerAvailable || state.policies.isEmpty()) {
            return Result.failure(IllegalStateException("Tile controls are unavailable"))
        }

        val cycleProfiles = state.displayProfiles.filter { profile ->
            profile.source != ProfileSource.VIRTUAL || profile.id == ProfileStateResolver.STOCK_PROFILE_ID
        }
        if (cycleProfiles.isEmpty()) {
            return Result.failure(IllegalStateException("No profiles available for tile cycling"))
        }

        val currentProfileId = state.lastAppliedDisplayProfileId
            ?.takeIf { id -> cycleProfiles.any { profile -> profile.id == id } }
            ?: state.activeDisplayProfileId
        val currentIndex = cycleProfiles.indexOfFirst { it.id == currentProfileId }
        val nextProfile = if (currentIndex == -1) {
            cycleProfiles.first()
        } else {
            cycleProfiles[(currentIndex + 1) % cycleProfiles.size]
        }

        return applyValues(
            policies = state.policies,
            selectedValues = nextProfile.maxFrequencies,
            isReset = nextProfile.id == ProfileStateResolver.STOCK_PROFILE_ID,
            appliedDisplayProfileId = nextProfile.id,
            floors = ambientFloors(), // an ambient profile apply: same rule as the in-app manual apply
        ).map {
            selectProfile(nextProfile.id.takeUnless { id -> id == ProfileStateResolver.STOCK_PROFILE_ID })
            nextProfile
        }
    }

    suspend fun createUserProfile(name: String, values: Map<Int, Int>) {
        val currentProfiles = realProfiles()
        profileStorage.saveProfile(
            PerformanceProfile(
                id = "user_${UUID.randomUUID()}",
                name = name,
                maxFrequencies = values,
                source = ProfileSource.USER,
                order = currentProfiles.size,
            ),
        )
    }

    suspend fun exportProfilesJson(): String {
        val profiles = realProfiles()
            .filter { profile -> profile.source != ProfileSource.VIRTUAL }
            .mapIndexed { index, profile ->
                profile.copy(
                    order = index,
                    isEditable = true,
                    isDeletable = true,
                )
            }
        return ProfileJsonCodec.encodeShareFile(
            profiles = profiles,
            socModel = bundledProfileProvider.currentSocModel(),
        )
    }

    suspend fun importProfilesJson(rawJson: String): Int {
        val state = observeState().first()
        val policyIds = state.policies.associateBy { it.id }
        val currentProfiles = state.displayProfiles.filter { it.source != ProfileSource.VIRTUAL }
        val defaultBundledProfiles = bundledProfileProvider.createProfiles(state.policies)
        val validProfiles = ProfileJsonCodec.parseShareProfiles(rawJson)
            .filter { profile ->
                profile.maxFrequencies.isNotEmpty() &&
                    profile.maxFrequencies.all { (policyId, frequency) ->
                        val policy = policyIds[policyId] ?: return@all false
                        frequency in policy.supportedFrequencies
                    }
            }

        val merge = mergeImportedProfiles(
            currentProfiles = currentProfiles,
            defaultBundledProfiles = defaultBundledProfiles,
            importedProfiles = validProfiles,
        )
        merge.restoredBundledProfileIds.forEach { bundledProfileId ->
            profileStorage.unmarkBundledProfileDeleted(bundledProfileId)
        }
        merge.profiles.forEach { profile ->
            profileStorage.saveProfile(profile)
        }
        return validProfiles.size
    }

    suspend fun updateProfile(profileId: String, name: String, values: Map<Int, Int>) {
        val existing = realProfiles().firstOrNull { it.id == profileId }
            ?: return
        if (existing.source == ProfileSource.BUNDLED) {
            profileStorage.unmarkBundledProfileDeleted(profileId)
        }
        profileStorage.saveProfile(
            existing.copy(
                name = name,
                maxFrequencies = values,
            ),
        )
    }

    suspend fun deleteProfile(profileId: String) {
        val existing = realProfiles().firstOrNull { it.id == profileId } ?: return
        if (existing.source == ProfileSource.BUNDLED) {
            profileStorage.markBundledProfileDeleted(profileId)
        } else {
            profileStorage.deleteProfile(profileId)
        }
        if (profileStorage.selectedProfileId.first() == profileId) {
            profileStorage.persistSelectedProfile(null)
        }
    }

    suspend fun moveProfile(profileId: String, offset: Int) {
        val state = observeState().first()
        val profiles = state.displayProfiles.toMutableList()
        val currentIndex = profiles.indexOfFirst { it.id == profileId }
        if (currentIndex == -1) return
        val targetIndex = (currentIndex + offset).coerceIn(0, profiles.lastIndex)
        if (currentIndex == targetIndex) return
        val profile = profiles.removeAt(currentIndex)
        profiles.add(targetIndex, profile)
        profileStorage.persistDisplayOrder(profiles.map { it.id })
        profileStorage.replaceProfiles(
            profiles
                .filter { it.source != ProfileSource.VIRTUAL }
                .mapIndexed { index, realProfile -> realProfile.copy(order = index) },
        )
    }

    suspend fun resetProfilesToDefault() {
        profileStorage.resetProfiles()
        profileStorage.persistSelectedProfile(null)
    }

    suspend fun selectProfile(profileId: String?) {
        profileStorage.persistSelectedProfile(profileId)
    }

    fun refreshLiveValues() {
        liveRefreshToken.update { it + 1 }
    }

    private fun mergeValues(
        policies: List<CpuPolicyInfo>,
        currentValues: Map<Int, Int>,
        persistedValues: Map<Int, Int>,
    ): Map<Int, Int> {
        return policies.associate { policy ->
            val supported = policy.supportedFrequencies.toSet()
            val persisted = persistedValues[policy.id]
            val safeValue = if (persisted != null && persisted in supported) {
                persisted
            } else {
                currentValues[policy.id] ?: policy.currentMaxFreq
            }
            policy.id to safeValue
        }
    }

    private suspend fun realProfiles(): List<PerformanceProfile> {
        val state = observeState().first()
        return state.displayProfiles.filter { it.source != ProfileSource.VIRTUAL }
    }

    private fun applyDisplayOrder(
        profiles: List<PerformanceProfile>,
        orderedIds: List<String>,
    ): List<PerformanceProfile> {
        if (orderedIds.isEmpty()) return profiles.sortedBy { it.order }
        val byId = profiles.associateBy { it.id }
        val ordered = orderedIds.mapNotNull(byId::get)
        val missing = profiles.filter { it.id !in orderedIds }.sortedBy { it.order }
        return ordered + missing
    }

}

internal fun mergeImportedProfiles(
    currentProfiles: List<PerformanceProfile>,
    defaultBundledProfiles: List<PerformanceProfile>,
    importedProfiles: List<PerformanceProfile>,
): ImportedProfileMerge {
    val currentById = currentProfiles.associateBy { it.id }
    val defaultBundledById = defaultBundledProfiles.associateBy { it.id }
    val restoredBundledProfileIds = mutableSetOf<String>()
    var nextNewProfileOrder = currentProfiles.size

    val profiles = importedProfiles.map { importedProfile ->
        val bundledProfile = defaultBundledById[importedProfile.id]
        if (bundledProfile != null) {
            restoredBundledProfileIds += bundledProfile.id
            val existing = currentById[importedProfile.id] ?: bundledProfile
            existing.copy(
                name = importedProfile.name,
                maxFrequencies = importedProfile.maxFrequencies,
                source = ProfileSource.BUNDLED,
                isEditable = true,
                isDeletable = true,
            )
        } else {
            val existing = currentById[importedProfile.id]
            existing?.copy(
                name = importedProfile.name,
                maxFrequencies = importedProfile.maxFrequencies,
                source = ProfileSource.USER,
                isEditable = true,
                isDeletable = true,
            )
                ?: importedProfile.copy(
                    source = ProfileSource.USER,
                    order = nextNewProfileOrder++,
                    isEditable = true,
                    isDeletable = true,
                )
        }
    }

    return ImportedProfileMerge(
        profiles = profiles,
        restoredBundledProfileIds = restoredBundledProfileIds,
    )
}
