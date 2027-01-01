package com.newoether.agora.mcp

import com.newoether.agora.tool.routerStringForPresentation

internal fun mcpToolIdForPresentation(rawArguments: String?): String? =
    routerStringForPresentation(rawArguments, "tool_id")
