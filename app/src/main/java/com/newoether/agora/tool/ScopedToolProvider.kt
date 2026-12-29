package com.newoether.agora.tool

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.viewmodel.GenerationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Project the admitted snapshot at every ToolProvider entry point, including direct and
 * streaming calls. A shared provider never stores the active call's settings or credentials.
 */
internal abstract class ScopedToolProvider<C : Any>(
    private val select: (GenerationContext) -> C,
) : ToolProvider {
    final override fun definitions(ctx: GenerationContext): List<ToolDefinition> =
        definitions(select(ctx))

    final override suspend fun execute(name: String, arguments: String, ctx: GenerationContext): String =
        execute(name, arguments, select(ctx))

    final override suspend fun executeOneShotResult(
        name: String,
        arguments: String,
        ctx: GenerationContext,
    ): ToolExecutionResult = executeOneShotResult(name, arguments, select(ctx))

    final override fun executeEvents(
        name: String,
        arguments: String,
        ctx: GenerationContext,
    ): Flow<ToolExecutionEvent> = executeEvents(name, arguments, select(ctx))

    protected abstract fun definitions(ctx: C): List<ToolDefinition>

    protected abstract suspend fun execute(name: String, arguments: String, ctx: C): String

    protected open suspend fun executeOneShotResult(
        name: String,
        arguments: String,
        ctx: C,
    ): ToolExecutionResult = ToolExecutionResult(execute(name, arguments, ctx))

    protected open fun executeEvents(name: String, arguments: String, ctx: C): Flow<ToolExecutionEvent> = flow {
        emit(ToolExecutionEvent.Completed(executeOneShotResult(name, arguments, ctx)))
    }
}
