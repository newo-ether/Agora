package com.newoether.agora.phone

import com.newoether.agora.tool.PhoneGrant
import com.newoether.agora.tool.PhoneAccess
import android.graphics.Bitmap
import android.graphics.Rect
import io.mockk.every
import io.mockk.mockk
import com.newoether.agora.model.RunEffectIdentity
import com.newoether.agora.model.ToolImageAttachment
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.runCurrent
import org.junit.Assert.*
import org.junit.Test

class PhoneToolProviderTest {
    private var time = 0L
    private val lease = PhoneControlLease { time }
    private val identity = RunEffectIdentity("conversation", 1, "run", 0, "batch")
    private val context = PhoneAccess(PhoneGrant(phoneEnabled = true, phoneReady = true), identity)
    private var config = PhoneUseSettings(enabled = true)
    private var accepted = true
    private var isLocked = false
    private var probes = 0
    private var platformEffects = 0
    private var readiness: suspend () -> Boolean = { true }
    private var gestureActive = false
    private var beforeGesture: suspend () -> Unit = {}
    private var beforeOperation: suspend () -> Unit = {}
    private var statusUpdate: suspend (String?) -> Unit = {}
    private var releaseControl: suspend (Long) -> Boolean = { true }
    private var operationStarts = 0
    private var operationEnds = 0
    private var foreground: suspend () -> String = { "allowed" }
    private val keys = mutableListOf<String>()
    private val taps = mutableListOf<Triple<Int, Int, Long>>()
    private var nodes = emptyList<PhoneNode>()
    private var dimensions = Triple(1080, 2400, 0)
    private val bitmap = mockk<Bitmap>(relaxed = true)
    private var screenshots = 0
    private var persisted = 0
    private var captureStarts = 0
    private var captureEnds = 0
    private var captureActive = false
    private var beforeCapture: suspend () -> Unit = {}
    private var afterCapture: suspend () -> Unit = {}
    private var afterNodes: suspend () -> Unit = {}
    private val backend = object : PhoneDevice {
        override suspend fun foreground(): String { platformEffects++; return foreground.invoke() }
        override suspend fun screenshot(): Bitmap { platformEffects++; screenshots++; return bitmap }
        override suspend fun nodes(): List<PhoneNode> { platformEffects++; afterNodes(); return nodes }
        override suspend fun tap(x: Int, y: Int, durationMs: Long) { platformEffects++; taps += Triple(x, y, durationMs) }
        override suspend fun swipe(x: Int, y: Int, endX: Int, endY: Int, durationMs: Long) { platformEffects++ }
        override suspend fun type(text: String) { platformEffects++ }
        override suspend fun key(key: String) { platformEffects++; keys += key }
        override suspend fun launch(packageName: String) { platformEffects++ }
        override suspend fun apps(): List<PhoneApp> { platformEffects++; return listOf(PhoneApp("allowed", "Allowed"), PhoneApp("private", "Private")) }
        override fun dimensions() = dimensions
    }
    private val provider = PhoneToolProvider(
        lease = lease, settings = { config }, accepts = { accepted && it == identity },
        title = { platformEffects++; "Title" }, checkEntry = { _, _ ->
            probes++; if (readiness()) null else "permission_lost:not_ready:notifications"
        }, locked = { isLocked },
        device = { platformEffects++; backend }, ownPackage = "agora", launcher = { "launcher" },
        persist = {
            persisted++
            ToolImageAttachment("fixture.png", "image/png", 100, 1080, 2400)
        },
        captured = { work ->
            captureStarts++
            captureActive = true
            try { beforeCapture(); work() } finally {
                captureActive = false
                captureEnds++
                afterCapture()
            }
        },
        showControl = { platformEffects++ }, gesture = { _, _, _, _, _, _, inject ->
            gestureActive = true
            try {
                beforeGesture()
                platformEffects++
                inject()
            } finally {
                gestureActive = false
            }
        },
        status = { platformEffects++; statusUpdate(it) },
        releaseControl = { releaseControl(it) },
        operating = { work ->
            operationStarts++
            assertFalse("Operation admission must follow capture cleanup", captureActive)
            try { beforeOperation(); work() } finally { operationEnds++ }
        },
    )
    private suspend fun claim() = provider.executeOneShotResult("phone_claim", "{}", context)
    private fun assertError(code: String, result: com.newoether.agora.tool.ToolExecutionResult) {
        assertTrue(result.isError)
        assertTrue(result.text, result.text.contains("\"error\":\"$code\""))
    }

    @Test fun explicitReleaseWaitsForPlatformRestorationAndReportsItsFailure() = runTest {
        assertFalse(claim().isError)
        val entered = CompletableDeferred<Long>()
        val restored = CompletableDeferred<Boolean>()
        releaseControl = { epoch -> entered.complete(epoch); restored.await() }
        val epoch = lease.held.value!!.epoch
        val released = async { provider.executeOneShotResult("phone_release", "{}", context) }
        assertEquals(epoch, entered.await())
        assertNull(lease.held.value)
        assertFalse(released.isCompleted)
        restored.complete(false)
        assertError("screen_timeout_restore_failed", released.await())
    }
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    @Test fun explicitReleaseReturnsSuccessOnlyAfterRestorationCompletes() = runTest {
        assertFalse(claim().isError)
        val restored = CompletableDeferred<Boolean>()
        releaseControl = { restored.await() }
        val released = async { provider.executeOneShotResult("phone_release", "{}", context) }
        runCurrent()
        assertFalse(released.isCompleted)
        restored.complete(true)
        assertFalse(released.await().isError)
        assertNull(lease.held.value)
    }
    @Test fun everyNonClaimToolWithoutLeaseHasNoEffectEvenWithMalformedArguments() = runTest {
        (PHONE_TOOL_NAMES - "phone_claim").forEach { name ->
            assertError("not_claimed", provider.executeOneShotResult(name, "malformed", context))
        }
        assertEquals(0, platformEffects)
        assertEquals(0, probes)
    }

    @Test fun occupiedAndRevokedCallsNeverProbeOrTouchDevice() = runTest {
        val other = identity.copy(conversationId = "other")
        lease.claim(other, "Other title")
        assertError("occupied", claim())
        assertEquals(0, probes)
        assertEquals(0, platformEffects)
        lease.releaseOwner(other.owner(), "released")
        val permit = (lease.claim(identity, "Title") as PhoneControlLease.Decision.Granted).permit
        lease.revokeByUser(identity.owner(), permit.epoch)
        PHONE_TOOL_NAMES.forEach { name -> assertError("released_by_user", provider.executeOneShotResult(name, "{", context)) }
        assertEquals(0, probes)
        assertEquals(0, platformEffects)
    }

    @Test fun staleExactBatchAndDisabledAdmissionHaveNoEffect() = runTest {
        assertError("stale_identity", provider.executeOneShotResult("phone_claim", "{}", context.copy(
            toolEffectIdentity = identity.copy(effectId = "old"),
        )))
        assertError("not_admitted", provider.executeOneShotResult("phone_claim", "{}", context.copy(grant = context.grant.copy(phoneEnabled = false))))
        assertEquals(0, probes)
        assertEquals(0, platformEffects)
    }

    @Test fun permissionLossAndLockReleaseInflightLease() = runTest {
        assertFalse(claim().isError)
        readiness = { false }
        assertError("permission_lost:not_ready:notifications", provider.executeOneShotResult("phone_key", "{\"key\":\"back\",\"screenshot\":false}", context))
        assertNull(lease.held.value)
        readiness = { true }
        assertFalse(claim().isError)
        isLocked = true
        assertError("screen_locked", provider.executeOneShotResult("phone_app_list", "{}", context))
        assertNull(lease.held.value)
    }

    @Test fun userRevocationDuringReadinessPreventsDeviceEffects() = runTest {
        assertFalse(claim().isError)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        readiness = { entered.complete(Unit); resume.await(); true }
        val before = platformEffects
        val result = async { provider.executeOneShotResult("phone_key", "{\"key\":\"home\",\"screenshot\":false}", context) }
        entered.await()
        lease.held.value!!.let { lease.revokeByUser(it.owner, it.epoch) }
        resume.complete(Unit)
        assertError("released_by_user", result.await())
        assertTrue(keys.isEmpty())
        // The status reset is a local projection; no backend was constructed or invoked.
        assertEquals(before + 1, platformEffects)
    }

    @Test fun blockedForegroundPrecedesCaptureAndFallsBackThroughBackThenHome() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "blocklist", blocklist = setOf("private"))
        foreground = { "private" }
        assertError("app_blocked", provider.executeOneShotResult("phone_screenshot", "{}", context))
        assertEquals(listOf("back", "home"), keys)
    }

    @Test fun backToAllowedAppAvoidsHomeAndAppListFiltersPackages() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "allowlist", allowlist = setOf("allowed"))
        foreground = { if (keys.isEmpty()) "private" else "allowed" }
        assertError("app_blocked", provider.executeOneShotResult("phone_ui_tree", "{}", context))
        assertEquals(listOf("back"), keys)
        val result = provider.executeOneShotResult("phone_app_list", "{}", context)
        assertFalse(result.isError)
        assertTrue(result.text.contains("Allowed"))
        assertFalse(result.text.contains("Private"))
    }

    @Test fun successfulCallsRenewAndReleaseRequiresNoBackend() = runTest {
        assertFalse(claim().isError)
        time = 200_000
        val result = provider.executeOneShotResult("phone_key", "{\"key\":\"back\",\"screenshot\":false}", context)
        assertFalse(result.isError)
        assertEquals(PhoneControlLease.IDLE_MS, lease.held.value!!.remainingMs)
        val before = keys.toList()
        assertFalse(provider.executeOneShotResult("phone_release", "{}", context).isError)
        assertNull(lease.held.value)
        assertEquals(before, keys)
    }

    @Test fun concurrentDeviceCallsRefuseWithoutWaitingOrRepeatingEffects() = runTest {
        assertFalse(claim().isError)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        readiness = { entered.complete(Unit); resume.await(); true }
        val inflight = async { provider.executeOneShotResult("phone_app_list", "{}", context) }
        entered.await()
        val before = platformEffects
        assertError("phone_busy", provider.executeOneShotResult("phone_app_list", "{}", context))
        assertEquals(before, platformEffects)
        resume.complete(Unit)
        assertFalse(inflight.await().isError)
        readiness = { true }
        assertFalse(provider.executeOneShotResult("phone_app_list", "{}", context).isError)
    }
    @Test fun losingRunWhileMovingOverlayPreventsGestureInjection() = runTest {
        assertFalse(claim().isError)
        val bounds = mockk<Rect>()
        every { bounds.centerX() } returns 100
        every { bounds.centerY() } returns 50
        nodes = listOf(PhoneNode(0, bounds, "Target", "Button", true, false, false, false))
        assertFalse(provider.executeOneShotResult("phone_ui_tree", "{}", context).isError)
        beforeGesture = { accepted = false }
        assertError("stale_identity", provider.executeOneShotResult("phone_tap", """{"node":0}""", context))
        assertTrue(taps.isEmpty())
        assertEquals(1, operationEnds)
    }

    @Test fun tapScreenshotsStartAfterGestureCleanupAndOnlyWhenRequested() = runTest {
        assertFalse(claim().isError)
        val bounds = mockk<Rect>()
        every { bounds.centerX() } returns 90
        every { bounds.centerY() } returns 30
        nodes = listOf(PhoneNode(0, bounds, "Target", "Button", true, false, false, false))
        assertFalse(provider.executeOneShotResult("phone_ui_tree", "{}", context).isError)
        beforeCapture = {
            assertFalse(gestureActive)
            assertEquals(2, taps.size)
            assertEquals(1, operationEnds)
        }
        assertFalse(provider.executeOneShotResult("phone_tap", """{"node":0}""", context).isError)
        assertEquals(0, captureStarts)
        val result = provider.executeOneShotResult("phone_tap", """{"node":0,"screenshot":true}""", context)
        assertFalse(result.text, result.isError)
        assertEquals(1, result.images.size)
        assertEquals(1, captureStarts)
        assertEquals(1, captureEnds)
        assertEquals(2, operationEnds)
    }

    @Test fun nodeTargetIgnoresOptionalCoordinatesForTapAndLongPress() = runTest {
        assertFalse(claim().isError)
        val bounds = mockk<Rect>()
        every { bounds.centerX() } returns 320
        every { bounds.centerY() } returns 640
        nodes = listOf(PhoneNode(0, bounds, "Target", "Button", true, false, false, false))
        assertFalse(provider.executeOneShotResult("phone_ui_tree", "{}", context).isError)
        for ((name, duration) in listOf("phone_tap" to 60L, "phone_long_press" to 800L)) {
            val result = provider.executeOneShotResult(name,
                """{"node":0,"x":0,"y":0,"screenshot":false}""", context)
            assertFalse(result.text, result.isError)
            assertEquals(Triple(320, 640, duration), taps.last())
            assertFalse(provider.executeOneShotResult(name,
                """{"node":0,"x":0,"y":0,"screenshot":false}""", context).isError)
        }
        assertEquals(4, taps.size)
    }

    @Test fun nodePriorityRetainsSnapshotAndIndexValidationWithoutCoordinateFallback() = runTest {
        assertFalse(claim().isError)
        val args = """{"node":0,"x":0,"y":0,"screenshot":false}"""
        assertError("ui_tree_required", provider.executeOneShotResult("phone_tap", args, context))
        assertFalse(provider.executeOneShotResult("phone_ui_tree", "{}", context).isError)
        assertError("invalid_node", provider.executeOneShotResult("phone_tap", args, context))
        dimensions = Triple(2400, 1080, 1)
        assertError("ui_tree_required", provider.executeOneShotResult("phone_tap", args, context))
        dimensions = Triple(1080, 2400, 0)
        foreground = { "another.allowed.app" }
        assertError("ui_tree_required", provider.executeOneShotResult("phone_tap", args, context))
        assertError("screenshot_required", provider.executeOneShotResult("phone_tap",
            """{"x":0,"y":0,"screenshot":false}""", context))
        assertTrue(taps.isEmpty())
    }

    @Test fun visibilityBarrierPrecedesDeviceWorkAndRechecksRevocation() = runTest {
        assertFalse(claim().isError)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        beforeOperation = { entered.complete(Unit); resume.await() }
        val before = platformEffects
        val pending = async { provider.executeOneShotResult("phone_key", """{"key":"home","screenshot":false}""", context) }
        entered.await()
        // Status is a local projection before the suspended window boundary.
        assertEquals(before + 1, platformEffects)
        lease.held.value!!.let { lease.revokeByUser(it.owner, it.epoch) }
        resume.complete(Unit)
        assertError("released_by_user", pending.await())
        assertTrue(keys.isEmpty())
        assertEquals(1, operationStarts)
        assertEquals(1, operationEnds)
        assertEquals(before + 2, platformEffects)
    }
    @Test fun visibilityScopeRestoresOnFailureAndCancellationAndDoesNotWrapClaimOrRelease() = runTest {
        assertFalse(claim().isError)
        assertEquals(0, operationStarts)
        foreground = { throw PhoneFailure("device_failure") }
        assertError("device_failure", provider.executeOneShotResult("phone_key", """{"key":"back","screenshot":false}""", context))
        assertEquals(1, operationEnds)
        val entered = CompletableDeferred<Unit>()
        beforeOperation = { entered.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        val pending = async { provider.executeOneShotResult("phone_key", """{"key":"home","screenshot":false}""", context) }
        entered.await(); pending.cancel(); pending.join()
        assertEquals(2, operationEnds)
        assertFalse(provider.executeOneShotResult("phone_release", "{}", context).isError)
        assertEquals(2, operationStarts)
    }
    @Test fun permissionChecksRunOncePerToolAndNeverInsideFences() = runTest {
        assertFalse(claim().isError)
        assertEquals(1, probes)
        beforeOperation = { readiness = { false } }
        assertFalse(provider.executeOneShotResult("phone_key", """{"key":"back","screenshot":false}""", context).isError)
        assertEquals(2, probes)
        assertNotNull(lease.held.value)
        time = 30_000
        assertNotNull(lease.held.value)
        assertEquals(2, probes)
    }
    @Test fun unexpectedReleaseIsVisibleOnNextRefusalAndSuccessfulReclaim() = runTest {
        assertFalse(claim().isError)
        time = 31_000
        lease.releaseOwner(identity.owner(), "permission_lost:shizuku_binder_dead")
        val refused = provider.executeOneShotResult("phone_app_list", "{}", context)
        assertError("not_claimed", refused)
        assertTrue(refused.text.contains("\"last_release\""))
        assertTrue(refused.text.contains("permission_lost:shizuku_binder_dead"))
        assertTrue(refused.text.contains("\"held_ms\":31000"))
        val reclaimed = claim()
        assertFalse(reclaimed.isError)
        assertTrue(reclaimed.text.contains("permission_lost:shizuku_binder_dead"))
    }
    @Test fun actualPermissionFailureReleasesButCommandErrorsAndTimeoutsKeepLease() = runTest {
        for (code in listOf("device_timeout", "device_command_failed", "permission_lost:root_denied",
            "permission_lost:accessibility_unavailable", "permission_lost:shizuku_security_exception")) {
            assertFalse(claim().isError)
            foreground = { throw PhoneFailure(code) }
            assertError(code, provider.executeOneShotResult("phone_app_list", "{}", context))
            if (code.startsWith("permission_lost:")) assertEquals(code, lease.recentReleases().last().reason)
            assertEquals(code, !code.startsWith("permission_lost:"), lease.held.value != null)
            foreground = { "allowed" }
        }
    }
    @Test fun platformSecurityExceptionReleasesWithModeSpecificDiagnostics() = runTest {
        assertFalse(claim().isError)
        foreground = { throw SecurityException("Accessibility dispatch denied") }
        assertError("permission_lost:accessibility_security_exception",
            provider.executeOneShotResult("phone_app_list", "{}", context))
        assertNull(lease.held.value)
        assertEquals("permission_lost:accessibility_security_exception", lease.recentReleases().single().reason)
    }
    @Test fun reclaimEntryFailureReleasesTheExistingEpoch() = runTest {
        assertFalse(claim().isError)
        val epoch = lease.held.value!!.epoch
        readiness = { false }
        assertError("permission_lost:not_ready:notifications", claim())
        assertNull(lease.held.value)
        assertEquals(epoch, lease.recentReleases().single().epoch)
    }
    @Test fun settingsChangeDuringSuspensionIsFencedWithoutAnotherPermissionProbe() = runTest {
        assertFalse(claim().isError)
        beforeOperation = { config = config.copy(enabled = false) }
        assertError("permission_lost:disabled", provider.executeOneShotResult("phone_key", """{"key":"back","screenshot":false}""", context))
        assertNull(lease.held.value)
        assertEquals(2, probes)
    }
    @Test fun onlyInputAndNavigationEnterTheOperationBoundary() = runTest {
        assertFalse(claim().isError)
        beforeOperation = { throw PhoneFailure("visibility_marker") }
        for (name in listOf("phone_app_list", "phone_ui_tree", "phone_screenshot")) {
            val result = provider.executeOneShotResult(name, "{}", context)
            assertFalse(result.text, result.isError)
        }
        assertEquals(0, operationStarts)
        assertEquals(0, operationEnds)
        assertEquals(1, captureStarts)
        assertEquals(1, captureEnds)
        assertEquals(1, screenshots)
        assertEquals(1, persisted)
        val actions = listOf("phone_tap", "phone_long_press", "phone_swipe", "phone_type",
            "phone_key", "phone_app_launch")
        actions.forEach { name ->
            assertError("visibility_marker", provider.executeOneShotResult(name, "{}", context))
        }
        assertEquals(actions.size, operationStarts)
        assertEquals(actions.size, operationEnds)
        assertTrue(keys.isEmpty())
        assertTrue(taps.isEmpty())
        assertFalse(provider.executeOneShotResult("phone_release", "{}", context).isError)
        assertEquals(actions.size, operationStarts)
    }

    @Test fun blockedReadOnlyToolsNavigateOnlyInsideTheOperationBoundary() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "blocklist", blocklist = setOf("private"))
        foreground = { "private" }
        var navigationAdmissions = 0
        beforeOperation = {
            assertTrue(keys.isEmpty())
            navigationAdmissions++
        }
        for (name in listOf("phone_app_list", "phone_ui_tree", "phone_screenshot")) {
            keys.clear()
            assertError("app_blocked", provider.executeOneShotResult(name, "{}", context))
            assertEquals(listOf("back", "home"), keys)
        }
        assertEquals(3, navigationAdmissions)
        assertEquals(3, operationStarts)
        assertEquals(3, operationEnds)
        assertEquals(0, captureStarts)
        assertEquals(0, screenshots)
    }

    @Test fun blockedAppAfterNodeReadDoesNotReturnTheTreeAndAdmitsNavigation() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "blocklist", blocklist = setOf("private"))
        afterNodes = { foreground = { "private" } }
        val result = provider.executeOneShotResult("phone_ui_tree", "{}", context)
        assertError("app_blocked", result)
        assertFalse(result.text.contains("\"nodes\""))
        assertEquals(listOf("back", "home"), keys)
        assertEquals(1, operationStarts)
        assertEquals(1, operationEnds)
    }

    @Test fun capturePrivacyChecksFinishHidingBeforeFallbackAndNeverPublishBlockedImages() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "blocklist", blocklist = setOf("private"))
        for (blockedAt in 2..4) {
            keys.clear()
            var checks = 0
            foreground = { if (++checks >= blockedAt) "private" else "allowed" }
            val result = provider.executeOneShotResult("phone_screenshot", "{}", context)
            assertError("app_blocked", result)
            assertTrue(result.images.isEmpty())
            assertEquals(listOf("back", "home"), keys)
            assertEquals(blockedAt - 1, operationStarts)
            assertEquals(operationStarts, operationEnds)
            assertEquals(0, persisted)
            assertFalse(captureActive)
        }
        assertEquals(2, captureStarts)
        assertEquals(2, captureEnds)
        assertEquals(1, screenshots)
        io.mockk.verify(exactly = 1) { bitmap.recycle() }
    }

    @Test fun captureFallbackRechecksRevocationAfterItsOperationWait() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "blocklist", blocklist = setOf("private"))
        beforeCapture = { foreground = { "private" } }
        beforeOperation = {
            assertEquals(1, captureEnds)
            lease.held.value!!.let { lease.revokeByUser(it.owner, it.epoch) }
        }
        assertError("released_by_user", provider.executeOneShotResult("phone_screenshot", "{}", context))
        assertTrue(keys.isEmpty())
        assertEquals(0, screenshots)
        assertEquals(0, persisted)
        assertEquals(1, operationStarts)
        assertEquals(1, operationEnds)
    }

    @Test fun actionScreenshotKeepsOneOperationScopeIncludingPrivacyFallback() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "blocklist", blocklist = setOf("private"))
        beforeCapture = { foreground = { "private" } }
        assertError("app_blocked", provider.executeOneShotResult("phone_key", """{"key":"back","screenshot":true}""", context))
        assertEquals(listOf("back", "back", "home"), keys)
        assertEquals(1, operationStarts)
        assertEquals(1, operationEnds)
        assertEquals(1, captureEnds)
        assertEquals(0, screenshots)
        assertEquals(0, persisted)
    }

    @Test fun cancellationDuringStandaloneCaptureRestoresWithoutOperationAdmission() = runTest {
        assertFalse(claim().isError)
        val entered = CompletableDeferred<Unit>()
        beforeCapture = { entered.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        val capture = async { provider.executeOneShotResult("phone_screenshot", "{}", context) }
        entered.await()
        capture.cancel(); capture.join()
        assertEquals(1, captureEnds)
        assertFalse(captureActive)
        assertEquals(0, operationStarts)
        assertEquals(0, screenshots)
        beforeCapture = {}
        assertFalse(provider.executeOneShotResult("phone_ui_tree", "{}", context).isError)
    }

    @Test fun settingsChangeWhileCaptureWaitsPreventsCaptureAndPersistence() = runTest {
        assertFalse(claim().isError)
        beforeCapture = { config = config.copy(enabled = false) }
        assertError("permission_lost:disabled", provider.executeOneShotResult("phone_screenshot", "{}", context))
        assertEquals(1, captureEnds)
        assertEquals(0, operationStarts)
        assertEquals(0, screenshots)
        assertEquals(0, persisted)
        assertNull(lease.held.value)
    }

    @Test fun captureCompletionStillFencesRevocationBeforePersistence() = runTest {
        assertFalse(claim().isError)
        afterCapture = { lease.held.value!!.let { lease.revokeByUser(it.owner, it.epoch) } }
        assertError("released_by_user", provider.executeOneShotResult("phone_screenshot", "{}", context))
        assertEquals(1, screenshots)
        assertEquals(0, persisted)
        assertEquals(0, operationStarts)
        io.mockk.verify(exactly = 1) { bitmap.recycle() }
    }

    @Test fun metadataFallbackRechecksRevocationAfterTheWindowWait() = runTest {
        assertFalse(claim().isError)
        config = config.copy(accessMode = "blocklist", blocklist = setOf("private"))
        foreground = { "private" }
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        beforeOperation = { entered.complete(Unit); resume.await() }
        val pending = async { provider.executeOneShotResult("phone_app_list", "{}", context) }
        entered.await()
        lease.held.value!!.let { lease.revokeByUser(it.owner, it.epoch) }
        resume.complete(Unit)
        assertError("released_by_user", pending.await())
        assertTrue(keys.isEmpty())
        assertEquals(1, operationStarts)
        assertEquals(1, operationEnds)
    }

    @Test fun metadataReadsStillFenceSettingsAndRestoreAfterCancellationWithoutWindowChanges() = runTest {
        assertFalse(claim().isError)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        foreground = { entered.complete(Unit); resume.await(); "allowed" }
        val changed = async { provider.executeOneShotResult("phone_app_list", "{}", context) }
        entered.await()
        config = config.copy(enabled = false)
        resume.complete(Unit)
        assertError("permission_lost:disabled", changed.await())
        assertNull(lease.held.value)
        config = config.copy(enabled = true)
        assertFalse(claim().isError)
        val reading = CompletableDeferred<Unit>()
        foreground = { reading.complete(Unit); kotlinx.coroutines.awaitCancellation() }
        val cancelled = async { provider.executeOneShotResult("phone_app_list", "{}", context) }
        reading.await()
        cancelled.cancel(); cancelled.join()
        foreground = { "allowed" }
        assertFalse(provider.executeOneShotResult("phone_app_list", "{}", context).isError)
        assertEquals(0, operationStarts)
        assertEquals(0, operationEnds)
        assertTrue(keys.isEmpty())
    }

    @Test fun targetDefinitionsExplainNodePriority() {
        for (name in listOf("phone_tap", "phone_long_press")) {
            val definition = provider.definitions(context).single { it.function.name == name }
            assertTrue(definition.function.parameters.properties.getValue("node")
                .description.contains("If node is given, x/y are ignored."))
        }
    }

    @Test fun statusPacingPrecedesWindowAdmissionAndFencesRevocationBeforeDeviceWork() = runTest {
        assertFalse(claim().isError)
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        statusUpdate = { if (it != null) { entered.complete(Unit); resume.await() } }
        val pending = async { provider.executeOneShotResult("phone_key",
            """{"key":"home","screenshot":false}""", context) }
        entered.await()
        assertEquals(0, operationStarts)
        lease.held.value!!.let { lease.revokeByUser(it.owner, it.epoch) }
        resume.complete(Unit)
        assertError("released_by_user", pending.await())
        assertTrue(keys.isEmpty())
        assertEquals(1, operationStarts)
        assertEquals(1, operationEnds)
    }

    @Test fun reusedNodeSnapshotStillRejectsAReplacementEpoch() = runTest {
        assertFalse(claim().isError)
        assertFalse(provider.executeOneShotResult("phone_ui_tree", "{}", context).isError)
        assertFalse(provider.executeOneShotResult("phone_release", "{}", context).isError)
        assertFalse(claim().isError)
        assertError("ui_tree_required", provider.executeOneShotResult("phone_tap",
            """{"node":0,"screenshot":false}""", context))
        assertTrue(taps.isEmpty())
    }

    @Test fun consecutiveCoordinatesReuseOneCalibratedScreenAndRejectRotation() = runTest {
        assertFalse(claim().isError)
        // Seed the provider's exact persisted screenshot calibration without a bitmap fixture.
        PhoneToolProvider::class.java.getDeclaredField("screen").apply { isAccessible = true }
            .set(provider, lease.held.value!!.epoch to PhoneScreenSpace(540, 1200, 1080, 2400, 0))
        repeat(3) {
            assertFalse(provider.executeOneShotResult("phone_tap",
                """{"x":160,"y":320,"screenshot":false}""", context).isError)
        }
        assertEquals(List(3) { Triple(320, 640, 60L) }, taps)
        dimensions = Triple(2400, 1080, 1)
        assertError("screen_changed", provider.executeOneShotResult("phone_tap",
            """{"x":160,"y":320,"screenshot":false}""", context))
        assertEquals(3, taps.size)
    }

    @Test fun definitionsDescribeOptionalObservationAndConsecutiveActions() {
        val definitions = provider.definitions(context).associateBy { it.function.name }
        val tap = definitions.getValue("phone_tap")
        assertTrue(definitions.getValue("phone_ui_tree").function.description.contains("without rereading the screen"))
        assertTrue(definitions.getValue("phone_screenshot").function.description
            .contains("Reuse known coordinates for consecutive actions"))
        assertTrue(tap.function.parameters.properties.getValue("screenshot").description.contains("Default false"))
    }

    @Test fun definitionsRespectFrozenReadinessAndAutomationLineage() {
        assertEquals(11, provider.definitions(context).size)
        assertTrue(provider.definitions(context.copy(grant = context.grant.copy(phoneReady = false))).isEmpty())
        assertTrue(provider.definitions(context.copy(grant = context.grant.copy(automationCaller = true))).isEmpty())
        assertEquals(11, provider.definitions(context.copy(grant = context.grant.copy(automationCaller = true, phoneAllowAutomation = true))).size)
        assertTrue(provider.definitions(context.copy(grant = context.grant.copy(phoneEnabled = false))).isEmpty())
    }
}
