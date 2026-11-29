package com.newoether.agora.tool

import com.newoether.agora.api.ToolDefinition
import com.newoether.agora.api.ToolFunction
import com.newoether.agora.api.ToolParameters
import com.newoether.agora.api.ToolProperty
import com.newoether.agora.util.SHELL_FILE_EDIT_MAX_OPERATIONS
import com.newoether.agora.util.SHELL_FILE_GREP_MAX_CONTEXT_LINES
import com.newoether.agora.viewmodel.GenerationContext

private const val EXPECTED_SHA256_DESCRIPTION =
    "Optional expected current SHA-256 (hex); nothing is written on mismatch."

private const val TAIL_LINES_DESCRIPTION =
    "Optional: return only the last N output lines. Combine with head_lines without duplicating overlap."

private const val HEAD_LINES_DESCRIPTION =
    "Optional: return only the first N output lines. Combine with tail_lines to show both ends."

private const val SHELL_DESCRIPTION =
    "Short summary of this shell call (max 4KB UTF-8)."

internal object ShellToolDefinitions {
    private fun shellListDescription(
        allDeviceNames: List<String>,
        standardServerNames: List<String>,
    ): String {
        val base = "List configured shell servers. Available: ${allDeviceNames.joinToString(", ")}."
        return if (standardServerNames.isNotEmpty() && standardServerNames.size < allDeviceNames.size) {
            "$base Durable jobs, images, and transfer: ${standardServerNames.joinToString(", ")}."
        } else {
            base
        }
    }

    private fun serverPropertyDescription(names: List<String>): String =
        if (names.size == 1) {
            "Shell server name (optional; defaults to ${names.single()})."
        } else {
            "Shell server name (see shell_list)."
        }

    fun build(ctx: GenerationContext): List<ToolDefinition> {
        if (!ctx.shellEnabled) return emptyList()
        val allDeviceNames = shellServerNames(ctx)
        if (allDeviceNames.isEmpty()) return emptyList()

        val standardServerNames = shellServerNames(ctx, standardOnly = true)
        val serverPropDesc = serverPropertyDescription(allDeviceNames)
        // Local Sandbox and Conch keep foreground execution durable when its wait budget expires.
        // timeout_ms is required so the model chooses how long this observation should wait.
        val shellRequiredParams =
            if (allDeviceNames.size == 1) listOf("description", "command", "timeout_ms")
            else listOf("description", "command", "server", "timeout_ms")

        val standardServerDescription = if (standardServerNames.isEmpty()) "" else serverPropertyDescription(
            standardServerNames,
        )
        val shellTools = buildList {
            add(ToolDefinition(function = ToolFunction(
                name = "shell_list",
                description = shellListDescription(allDeviceNames, standardServerNames),
                parameters = ToolParameters(properties = mapOf("description" to ToolProperty("string", SHELL_DESCRIPTION)), required = listOf("description"))
            )))
            add(ToolDefinition(function = ToolFunction(
                name = "shell_exec",
                description = "Execute a shell command with up to 1MB of retained output. On Local Sandbox and Conch, jobs and bounded output persist independently of the tool/provider instance and can be managed via shell_job_*; after app process death, unfinished Local Sandbox jobs are marked interrupted and are never replayed.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "description" to ToolProperty("string", SHELL_DESCRIPTION),
                        "command" to ToolProperty("string", "Shell command to execute (max 64KB UTF-8)."),
                        "server" to ToolProperty("string", serverPropDesc),
                        "timeout_ms" to ToolProperty("integer", "Required. Foreground wait budget in ms (hard ceiling 295000ms); on Local Sandbox and Conch, a command still running at expiry continues as the same durable job and returns its job_id (never killed or restarted). With background=true, caps total runtime instead and kills the process tree on expiry (default server cap 30m, max 2h)."),
                        "workdir" to ToolProperty("string", "Optional working directory (max 32KB UTF-8)."),
                        "background" to ToolProperty("boolean", "Optional (default false). Start a durable background job on Local Sandbox or Conch and return its job_id immediately; timeout_ms then caps its runtime."),
                        "head_lines" to ToolProperty("integer", HEAD_LINES_DESCRIPTION),
                        "tail_lines" to ToolProperty("integer", TAIL_LINES_DESCRIPTION),
                    ),
                    required = shellRequiredParams
                )
            )))
            if (standardServerNames.isNotEmpty()) {
                val jobRequired = if (standardServerNames.size == 1) {
                    listOf("description")
                } else {
                    listOf("description", "server")
                }
                add(ToolDefinition(function = ToolFunction(
                    name = "shell_job_list",
                    description = "List retained shell jobs on Local Sandbox or Conch, including completed foreground commands. Paginate with next_offset while has_more is true.",
                    parameters = ToolParameters(
                        properties = mapOf(
                            "description" to ToolProperty("string", SHELL_DESCRIPTION),
                            "server" to ToolProperty("string", standardServerDescription),
                            "offset" to ToolProperty("integer", "Zero-based page offset (default 0)."),
                            "limit" to ToolProperty("integer", "Max jobs per page (default and max 100)."),
                        ),
                        required = jobRequired,
                    ),
                )))
                add(ToolDefinition(function = ToolFunction(
                    name = "shell_job_get",
                    description = "Get status and bounded output for a Local Sandbox or Conch shell job. Prefer shell_job_wait to block.",
                    parameters = ToolParameters(
                        properties = mapOf(
                            "head_lines" to ToolProperty("integer", HEAD_LINES_DESCRIPTION),
                            "tail_lines" to ToolProperty("integer", TAIL_LINES_DESCRIPTION),
                            "job_id" to ToolProperty("string", "Shell job id."),
                            "description" to ToolProperty("string", SHELL_DESCRIPTION),
                            "server" to ToolProperty("string", standardServerDescription),
                        ),
                        required = listOf("job_id") + jobRequired,
                    ),
                )))
                add(ToolDefinition(function = ToolFunction(
                    name = "shell_job_wait",
                    description = "Block until a Local Sandbox or Conch shell job finishes or timeout_ms elapses. On timeout, returns current retained output and leaves the job running; call shell_job_wait again to keep waiting.",
                    parameters = ToolParameters(
                        properties = mapOf(
                            "job_id" to ToolProperty("string", "Shell job id."),
                            "timeout_ms" to ToolProperty("integer", "Required. Max ms to wait per call (clamped to ${ShellDurableJobExecutor.maxWaitMs(ctx)}ms)."),
                            "description" to ToolProperty("string", SHELL_DESCRIPTION),
                            "server" to ToolProperty("string", standardServerDescription),
                            "head_lines" to ToolProperty("integer", HEAD_LINES_DESCRIPTION),
                            "tail_lines" to ToolProperty("integer", TAIL_LINES_DESCRIPTION),
                        ),
                        required = listOf("job_id", "timeout_ms") + jobRequired,
                    ),
                )))
                add(ToolDefinition(function = ToolFunction(
                    name = "shell_job_stop",
                    description = "Stop a running Local Sandbox or Conch shell job and its process tree.",
                    parameters = ToolParameters(
                        properties = mapOf(
                            "job_id" to ToolProperty("string", "Shell job id."),
                            "description" to ToolProperty("string", SHELL_DESCRIPTION),
                            "server" to ToolProperty("string", standardServerDescription),
                        ),
                        required = listOf("job_id") + jobRequired,
                    ),
                )))
            }
        }

        val fileServerProperty = ToolProperty("string", serverPropDesc)
        val fileRequired = if (allDeviceNames.size == 1) emptyList<String>() else listOf("server")

        val fileTools = listOf(
            ToolDefinition(function = ToolFunction(
                name = "file_read",
                description = "Read a disk file on a shell server or Local Sandbox (use memory_read for Agora memory). Default byte mode returns a raw slice with pagination metadata; line mode (start_line and/or max_lines) returns numbered lines and scans at most 16MB from offset.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to ToolProperty("string", "Absolute file path."),
                        "server" to fileServerProperty,
                        "offset" to ToolProperty("integer", "Optional byte offset. In line mode, line 1 starts at this offset."),
                        "limit" to ToolProperty("integer", "Optional byte mode limit (default and max 1MB; 0 or null uses default)."),
                        "start_line" to ToolProperty("integer", "Optional line mode 1-based start line (0 or null unset)."),
                        "max_lines" to ToolProperty("integer", "Optional line mode max lines (default $FILE_READ_DEFAULT_LINES, max $FILE_READ_MAX_LINES; 0 or null unset).")
                    ),
                    required = listOf("path") + fileRequired
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "file_write",
                description = "Write UTF-8 content to a file. Returns the new sha256.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to ToolProperty("string", "Absolute file path."),
                        "content" to ToolProperty("string", "UTF-8 content to write (max 1MB)."),
                        "server" to fileServerProperty,
                        "expected_sha256" to ToolProperty("string", EXPECTED_SHA256_DESCRIPTION),
                    ),
                    required = listOf("path", "content") + fileRequired
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "file_edit",
                description = "Replace old_string with new_string in a file (must match once unless replace_all is true). Use file_multi_edit for multiple edits. Returns the new sha256 and edited snippets.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to ToolProperty("string", "Absolute file path."),
                        "old_string" to ToolProperty("string", "Exact text to match (LF and CRLF treated as equivalent)."),
                        "new_string" to ToolProperty("string", "Replacement text (may be empty to delete). Preserves matched/file line endings."),
                        "server" to fileServerProperty,
                        "replace_all" to ToolProperty("boolean", "Optional (default false): replace all occurrences."),
                        "expected_sha256" to ToolProperty("string", EXPECTED_SHA256_DESCRIPTION),
                    ),
                    required = listOf("path", "old_string", "new_string") + fileRequired
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "file_multi_edit",
                description = "Apply ordered replacements to one file atomically; each edit sees the prior result, and nothing is written if any fails.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to ToolProperty("string", "Absolute file path."),
                        "server" to fileServerProperty,
                        "edits" to ToolProperty(
                            "array",
                            "1 to $SHELL_FILE_EDIT_MAX_OPERATIONS ordered replacements (LF/CRLF equivalent).",
                            items = ToolProperty(
                                "object",
                                "One replacement.",
                                properties = mapOf(
                                    "old_string" to ToolProperty("string", "Exact non-empty text to find."),
                                    "new_string" to ToolProperty("string", "Replacement text (may be empty)."),
                                    "replace_all" to ToolProperty("boolean", "Optional (default false): replace all occurrences."),
                                ),
                                required = listOf("old_string", "new_string"),
                            ),
                        ),
                        "expected_sha256" to ToolProperty("string", EXPECTED_SHA256_DESCRIPTION),
                    ),
                    required = listOf("path", "edits") + fileRequired
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "file_glob",
                description = "List up to 1000 files matching a glob pattern, skipping .git/.hg/.svn. Patterns without '/' match names at any depth; '**' crosses directories. Returns truncated flag.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "pattern" to ToolProperty("string", "Glob pattern (e.g. '*.go', '*.md')."),
                        "server" to fileServerProperty,
                        "path" to ToolProperty("string", "Optional base directory."),
                        "depth" to ToolProperty("integer", "Max directory depth below path: 1 = base only, 0 = unlimited; omit for server default.")
                    ),
                    required = listOf("pattern") + fileRequired
                )
            )),
            ToolDefinition(function = ToolFunction(
                name = "file_grep",
                description = "Search for up to 500 regex matches in files, skipping files over 500KB and .git/.hg/.svn. Returns skipped_large_files count and truncated flag.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "pattern" to ToolProperty("string", "Regular expression to search for."),
                        "server" to fileServerProperty,
                        "path" to ToolProperty("string", "Optional file or directory to search."),
                        "glob" to ToolProperty("string", "Optional glob filter for file names."),
                        "case_insensitive" to ToolProperty("boolean", "Optional (default false): case-insensitive match."),
                        "context" to ToolProperty("integer", "Optional context lines before and after each match (default 0, clamped to 0-$SHELL_FILE_GREP_MAX_CONTEXT_LINES).")
                    ),
                    required = listOf("pattern") + fileRequired
                )
            ))
        )

        val imageTools = if (standardServerNames.isEmpty()) {
            emptyList()
        } else {
            val imageRequired = if (standardServerNames.size == 1) {
                listOf("path")
            } else {
                listOf("path", "server")
            }
            listOf(
                ToolDefinition(
                    function = ToolFunction(
                        name = "file_view_image",
                        description =
                            "Load an image from Local Sandbox or Conch as visual context.",
                        parameters = ToolParameters(
                            properties = mapOf(
                                "path" to ToolProperty(
                                    "string",
                                    "Absolute image path.",
                                ),
                                "server" to ToolProperty("string", standardServerDescription),
                            ),
                            required = imageRequired,
                        ),
                    ),
                ),
            )
        }

        return shellTools + fileTools + imageTools + fileTransferDefinition()
    }

    /**
     * Low Context Mode shell surface: shell_list, shell_exec and file_view_image with compact
     * descriptions. Durable-job management and the file_* family stay out of the small window;
     * shell_exec covers their reads and edits through ordinary commands.
     */
    fun buildMinimal(ctx: GenerationContext): List<ToolDefinition> {
        if (!ctx.shellEnabled) return emptyList()
        val allDeviceNames = shellServerNames(ctx)
        if (allDeviceNames.isEmpty()) return emptyList()
        val standardServerNames = shellServerNames(ctx, standardOnly = true)
        val serverPropDesc = serverPropertyDescription(allDeviceNames)
        val shellRequiredParams =
            if (allDeviceNames.size == 1) listOf("description", "command", "timeout_ms")
            else listOf("description", "command", "server", "timeout_ms")
        val tools = mutableListOf(
            ToolDefinition(function = ToolFunction(
                name = "shell_list",
                description = shellListDescription(allDeviceNames, standardServerNames),
                parameters = ToolParameters(
                    properties = mapOf("description" to ToolProperty("string", SHELL_DESCRIPTION)),
                    required = listOf("description"),
                ),
            )),
            ToolDefinition(function = ToolFunction(
                name = "shell_exec",
                description = "Execute a shell command and return bounded output. A command still running " +
                    "when the wait budget expires keeps running as a durable job; the result then carries its job_id.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "description" to ToolProperty("string", SHELL_DESCRIPTION),
                        "command" to ToolProperty("string", "Shell command to execute."),
                        "server" to ToolProperty("string", serverPropDesc),
                        "timeout_ms" to ToolProperty("integer", "Required. Foreground wait budget in ms."),
                        "workdir" to ToolProperty("string", "Optional working directory."),
                        "head_lines" to ToolProperty("integer", "Optional: return only the first N output lines."),
                        "tail_lines" to ToolProperty("integer", "Optional: return only the last N output lines."),
                    ),
                    required = shellRequiredParams,
                ),
            )),
        )
        if (standardServerNames.isNotEmpty()) {
            val standardServerDescription = serverPropertyDescription(standardServerNames)
            tools += ToolDefinition(function = ToolFunction(
                name = "file_view_image",
                description = "Load an image from Local Sandbox or Conch as visual context.",
                parameters = ToolParameters(
                    properties = mapOf(
                        "path" to ToolProperty("string", "Absolute image path."),
                        "server" to ToolProperty("string", standardServerDescription),
                    ),
                    required = if (standardServerNames.size == 1) listOf("path") else listOf("path", "server"),
                ),
            ))
        }
        return tools
    }
}
