package com.newoether.agora.viewmodel

import com.newoether.agora.data.ProviderCatalogStore
import com.newoether.agora.data.ModelDiscoveryPlan
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

internal data class ProviderModelSyncRequest(
    val failureLabels: ModelSyncFailureLabels,
    val globalProviderName: String,
    val onlyIfChanged: Boolean = false,
)

internal data class ProviderModelSyncOutcome(
    val failures: List<ProviderModelSyncFailure>,
    val successfulProviderCount: Int,
    val skippedProviderCount: Int,
)

/**
 * Owns one full-provider model-sync lifecycle and its in-flight admission flag.
 *
 * Single-provider onboarding fetches deliberately bypass the full-sync flag and presentation
 * result. They retain caller-owned cancellation while sharing the same ProviderRegistry boundary.
 */
internal class ProviderModelSyncController(
    private val providers: ProviderRegistry,
    private val catalog: ProviderCatalogStore,
    private val scope: CoroutineScope,
) {
    private val _isSyncing = MutableStateFlow(false)
    val isSyncing: StateFlow<Boolean> = _isSyncing.asStateFlow()

    fun start(
        request: ProviderModelSyncRequest,
        onCompleted: suspend (ProviderModelSyncOutcome) -> Unit,
    ) {
        scope.launch {
            if (!_isSyncing.compareAndSet(false, true)) return@launch
            val outcome = try {
                val attempt = catalog.plan()
                if (request.onlyIfChanged && !attempt.changed) return@launch
                synchronize(request, attempt)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val failure = ProviderModelSyncFailure(
                    request.globalProviderName, modelSyncFailureReason(error, request.failureLabels),
                )
                ProviderModelSyncOutcome(listOf(failure), 0, 0)
            } finally {
                _isSyncing.value = false
            }
            onCompleted(outcome)
        }
    }

    private suspend fun synchronize(
        request: ProviderModelSyncRequest,
        attempt: ModelDiscoveryPlan,
    ): ProviderModelSyncOutcome {
        val failures = mutableListOf<ProviderModelSyncFailure>()
        var successfulProviderCount = 0
        var skippedProviderCount = 0

        try {
            providers.awaitInitialSync()
            attempt.names.forEach { name ->
                try {
                    if (providers.fetchModelsForProvider(name).isEmpty()) skippedProviderCount++
                    else successfulProviderCount++
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    failures += ProviderModelSyncFailure(
                        providerName = name,
                        reason = modelSyncFailureReason(error, request.failureLabels),
                    )
                }
            }

            catalog.reconcileEnabled()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failures += ProviderModelSyncFailure(
                providerName = request.globalProviderName,
                reason = modelSyncFailureReason(error, request.failureLabels),
            )
        }

        try {
            catalog.recordAttempt(attempt)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            failures += ProviderModelSyncFailure(
                providerName = request.globalProviderName,
                reason = modelSyncFailureReason(error, request.failureLabels),
            )
        }

        return ProviderModelSyncOutcome(
            failures = failures,
            successfulProviderCount = successfulProviderCount,
            skippedProviderCount = skippedProviderCount,
        )
    }
}
