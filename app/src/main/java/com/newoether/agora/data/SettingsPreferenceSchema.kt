package com.newoether.agora.data

import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.newoether.agora.model.ToolCallDisplayModes

internal val SELECTED_MODEL = stringPreferencesKey("selected_model")
internal val AVAILABLE_MODELS_JSON = stringPreferencesKey("available_models_json")
internal val CUSTOM_MODELS = stringSetPreferencesKey("custom_models")
internal val ENABLED_MODELS = stringSetPreferencesKey("enabled_models")

internal val API_KEYS_JSON = stringPreferencesKey("api_keys_json")
internal val ACTIVE_API_KEY_IDS_JSON = stringPreferencesKey("active_api_key_ids_json")

internal val SYSTEM_PROMPTS_JSON = stringPreferencesKey("system_prompts_json")
internal val ACTIVE_SYSTEM_PROMPT_ID = stringPreferencesKey("active_system_prompt_id")
internal val MODEL_ALIASES_JSON = stringPreferencesKey("model_aliases_json")
internal val MODEL_PROVIDER_NAMES_JSON = stringPreferencesKey("model_provider_names_json")
internal val CONTEXT_TOKEN_BUDGET = stringPreferencesKey("context_token_budget")
/** Legacy logical-message window, retained only as a migration source. */
internal val MAX_CONTEXT_WINDOW = stringPreferencesKey("max_context_window")
internal val VISUALIZE_CONTEXT_ROLLOUT = booleanPreferencesKey("visualize_context_rollout")
internal val CONTEXT_COMPACT_ENABLED = booleanPreferencesKey("context_compact_enabled")
internal val CONTEXT_COMPACT_MODEL = stringPreferencesKey("context_compact_model")
internal val CONTEXT_COMPACT_PROMPT = stringPreferencesKey("context_compact_prompt")
internal val CONTEXT_COMPACT_RETAIN_COUNT = intPreferencesKey("context_compact_retain_count")
internal val CONTEXT_COMPACT_PRESERVE_SYSTEM_PROMPT =
    booleanPreferencesKey("context_compact_preserve_system_prompt")
internal val CONTEXT_COMPACT_THRESHOLD_PERCENT = intPreferencesKey("context_compact_threshold_percent")
internal val CODE_EXECUTION_ENABLED = booleanPreferencesKey("code_execution_enabled")
internal val GOOGLE_SEARCH_ENABLED = booleanPreferencesKey("google_search_enabled")
internal val THINKING_ENABLED = booleanPreferencesKey("thinking_enabled")
internal val THINKING_LEVEL = stringPreferencesKey("thinking_level")
internal val THINKING_BUDGET_ENABLED = booleanPreferencesKey("thinking_budget_enabled")

internal val THINKING_BUDGET_TOKENS = intPreferencesKey("thinking_budget_tokens")
internal val OPENAI_SERVICE_TIER_ENABLED = booleanPreferencesKey("openai_service_tier_enabled")
internal val OPENAI_SERVICE_TIER = stringPreferencesKey("openai_service_tier")
internal val OPENAI_RESPONSES_API_ENABLED = booleanPreferencesKey("openai_responses_api_enabled")
/** Send `reasoning_content` on every assistant history turn, empty when none was stored (#198). */
internal val REPLAY_REASONING_IN_HISTORY = booleanPreferencesKey("replay_reasoning_in_history")
internal val ANTHROPIC_CACHE_ENABLED = booleanPreferencesKey("anthropic_cache_enabled")
internal val ANTHROPIC_CACHE_TTL = stringPreferencesKey("anthropic_cache_ttl")
internal val PROVIDER_BASE_URLS = stringPreferencesKey("provider_base_urls")
internal val CUSTOM_ENDPOINT_RESOLUTIONS_JSON = stringPreferencesKey("custom_endpoint_resolutions_json")
internal val TITLE_GENERATION_ENABLED = booleanPreferencesKey("title_generation_enabled")
internal val TITLE_GENERATION_MODEL = stringPreferencesKey("title_generation_model")
internal val TITLE_GENERATION_PROMPT = stringPreferencesKey("title_generation_prompt")
internal val TITLE_GENERATION_NOTIFICATIONS_ENABLED =
    booleanPreferencesKey("title_generation_notifications_enabled")
internal val IMAGE_TRANSCRIPTION_ENABLED =
    booleanPreferencesKey("image_transcription_enabled")
internal val IMAGE_TRANSCRIPTION_ENABLED_MODELS = stringSetPreferencesKey("image_transcription_enabled_models")
internal val IMAGE_TRANSCRIPTION_MODEL = stringPreferencesKey("image_transcription_model")
internal val IMAGE_TRANSCRIPTION_BATCH_SIZE = intPreferencesKey("image_transcription_batch_size")
internal val IMAGE_TRANSCRIPTION_PROMPT = stringPreferencesKey("image_transcription_prompt")
internal val ACCESS_PAST_CONVERSATIONS = booleanPreferencesKey("access_past_conversations")
internal val ACCESS_SAVED_MEMORIES = booleanPreferencesKey("access_saved_memories")
internal val ACCESS_ACTIVE_MEMORY = booleanPreferencesKey("access_active_memory")
internal val HINDSIGHT_MEMORY_ENABLED = booleanPreferencesKey("hindsight_memory_enabled")
internal val HINDSIGHT_MEMORY_BASE_URL = stringPreferencesKey("hindsight_memory_base_url")
internal val HINDSIGHT_MEMORY_BANK_ID = stringPreferencesKey("hindsight_memory_bank_id")
internal val HINDSIGHT_MEMORY_API_KEY = stringPreferencesKey("hindsight_memory_api_key")
internal val HINDSIGHT_MEMORY_PROJECT_NAME = stringPreferencesKey("hindsight_memory_project_name")
internal val HINDSIGHT_MEMORY_SCOPING = stringPreferencesKey("hindsight_memory_scoping")
internal val HINDSIGHT_MEMORY_GLOBAL_SCOPE = booleanPreferencesKey("hindsight_memory_global_scope")
internal val HINDSIGHT_MEMORY_AUTO_RECALL = booleanPreferencesKey("hindsight_memory_auto_recall")
internal val HINDSIGHT_MEMORY_RECALL_BUDGET = stringPreferencesKey("hindsight_memory_recall_budget")
internal val HINDSIGHT_MEMORY_RECALL_MAX_TOKENS = intPreferencesKey("hindsight_memory_recall_max_tokens")
internal val HINDSIGHT_MEMORY_RECALL_CONTEXT_TURNS = intPreferencesKey("hindsight_memory_recall_context_turns")
internal val HINDSIGHT_MEMORY_RECALL_MAX_QUERY_CHARS = intPreferencesKey("hindsight_memory_recall_max_query_chars")
internal val HINDSIGHT_MEMORY_AUTO_RETAIN = booleanPreferencesKey("hindsight_memory_auto_retain")
internal val HINDSIGHT_MEMORY_RETAIN_EVERY_N_TURNS = intPreferencesKey("hindsight_memory_retain_every_n_turns")
internal val HINDSIGHT_MEMORY_RETAIN_MODE = stringPreferencesKey("hindsight_memory_retain_mode")
internal val HINDSIGHT_MEMORY_CONVERSATION_TAGS = stringPreferencesKey("hindsight_memory_conversation_tags")
internal val HINDSIGHT_MEMORY_MENTAL_MODELS = booleanPreferencesKey("hindsight_memory_mental_models")
internal val HINDSIGHT_MEMORY_RECALL_TIMEOUT_MS = longPreferencesKey("hindsight_memory_recall_timeout_ms")
internal val HINDSIGHT_MEMORY_RETAIN_TIMEOUT_MS = longPreferencesKey("hindsight_memory_retain_timeout_ms")
internal val HINDSIGHT_MEMORY_REFLECT_TIMEOUT_MS = longPreferencesKey("hindsight_memory_reflect_timeout_ms")
internal val ACCESS_SKILLS = booleanPreferencesKey("access_skills")
internal val ACCESS_SKILLS_MODIFY = booleanPreferencesKey("access_skills_modify")
internal val RAG_SEARCH_ENABLED = booleanPreferencesKey("rag_search_enabled")
internal val MODEL_SEARCH_METHOD = stringPreferencesKey("model_search_method")
internal val MANUAL_SEARCH_METHOD = stringPreferencesKey("manual_search_method")
internal val ATTACHMENT_MODE = stringPreferencesKey("attachment_mode")
internal val EMBEDDING_MODELS_JSON = stringPreferencesKey("embedding_models_json")
internal val ACTIVE_EMBEDDING_MODEL_ID = stringPreferencesKey("active_embedding_model_id")
internal val APP_LANGUAGE = stringPreferencesKey("app_language")
internal val WEB_SEARCH_ENABLED = booleanPreferencesKey("web_search_enabled")
internal val WEB_SEARCH_PROVIDER = stringPreferencesKey("web_search_provider")
internal val WEB_SEARCH_API_KEYS_JSON = stringPreferencesKey("web_search_api_keys_json")
internal val WEB_SEARCH_NUM_RESULTS = intPreferencesKey("web_search_num_results")
internal val WEB_SEARCH_BASE_URL = stringPreferencesKey("web_search_base_url")
internal val IMAGE_GEN_ENABLED = booleanPreferencesKey("image_gen_enabled")
// Selected image model as "Provider:modelId"; provider creds are reused (no separate key/url).
internal val IMAGE_GEN_MODEL = stringPreferencesKey("image_gen_model")
internal val IMAGE_GEN_SIZE = stringPreferencesKey("image_gen_size")
internal val SEARCH_CONTEXT_WINDOW = intPreferencesKey("search_context_window")
internal val SEARCH_MATCH_LIMIT = intPreferencesKey("search_match_limit")
internal val RAG_THRESHOLD = stringPreferencesKey("rag_threshold")
internal val AUTO_CACHE_ENABLED = booleanPreferencesKey("auto_cache_enabled")
internal val SHOW_UNCACHED_NOTIFICATION = booleanPreferencesKey("show_uncached_notification")
internal val AUTO_UPDATE_CHECK = booleanPreferencesKey("auto_update_check")
internal val LAST_UPDATE_CHECK_TIME = longPreferencesKey("last_update_check_time")
internal val LOCAL_CHAT_MODELS_JSON = stringPreferencesKey("local_chat_models_json")
internal val LOCAL_MODEL_IDLE_RETENTION_MINUTES =
    intPreferencesKey("local_model_idle_retention_minutes")
internal val LOCAL_LOW_CONTEXT_MODE_ENABLED =
    booleanPreferencesKey("local_low_context_mode_enabled")
internal val LOCAL_INFERENCE_THREADS = intPreferencesKey("local_inference_threads")
internal val LOCAL_KV_CACHE_TYPE = stringPreferencesKey("local_kv_cache_type")
/** Local models whose chat template proved unable to express tools; the composer greys tool switches. */
internal val LOCAL_TOOL_INCAPABLE_MODELS = stringSetPreferencesKey("local_tool_incapable_models")
internal val CUSTOM_PROVIDERS_JSON = stringPreferencesKey("custom_providers_json")
internal val SHELL_ENABLED = booleanPreferencesKey("shell_enabled")
internal val AUTOMATION_TOOLS_ENABLED = booleanPreferencesKey("automation_tools_enabled")
internal val EXACT_EXECUTION_ENABLED = booleanPreferencesKey("exact_execution_enabled")
internal val AUTOMATION_WAKE_LOCK_ENABLED = booleanPreferencesKey("automation_wake_lock_enabled")
internal val PROXY_ENABLED = booleanPreferencesKey("proxy_enabled")
internal val PROXY_TYPE = stringPreferencesKey("proxy_type")
internal val PROXY_HOST = stringPreferencesKey("proxy_host")
internal val PROXY_PORT = stringPreferencesKey("proxy_port")
internal val PROXY_USERNAME = stringPreferencesKey("proxy_username")
internal val PROXY_PASSWORD = stringPreferencesKey("proxy_password")
internal val PROXY_BYPASS = stringPreferencesKey("proxy_bypass")
internal val SHELL_CONFIRM_ENABLED = booleanPreferencesKey("shell_confirm_enabled")
internal val ASK_USER_ENABLED = booleanPreferencesKey("ask_user_enabled")
internal val ASK_USER_TIMEOUT_MINUTES = intPreferencesKey("ask_user_timeout_minutes")
internal val TODO_ENABLED = booleanPreferencesKey("todo_enabled")
internal val GOAL_ENABLED = booleanPreferencesKey("goal_enabled")
internal val PLAN_AFTER_COMPACT = booleanPreferencesKey("plan_after_compact")
internal val SUBAGENT_TOOLS_ENABLED = booleanPreferencesKey("subagent_tools_enabled")
internal val SUBAGENT_DELETE_ENABLED = booleanPreferencesKey("subagent_delete_enabled")
internal val SUBAGENT_MAX_TOTAL = intPreferencesKey("subagent_max_total")
internal val SUBAGENT_MAX_CONCURRENT = intPreferencesKey("subagent_max_concurrent")
internal val SUBAGENT_CAPSULE_DISPLAY_MODE = stringPreferencesKey("subagent_capsule_display_mode")
internal val SUBAGENT_ENABLED_MODELS = stringSetPreferencesKey("subagent_enabled_models")
internal val SUBAGENT_RECOMMENDED_MODEL = stringPreferencesKey("subagent_recommended_model")
internal val SHELL_DEVICES_JSON = stringPreferencesKey("shell_devices_json")
internal val MCP_SERVERS_JSON = stringPreferencesKey("mcp_servers_json")
internal val SANDBOX_ENABLED = booleanPreferencesKey("sandbox_enabled")
internal val SANDBOX_SHARED_STORAGE_ENABLED =
    booleanPreferencesKey("sandbox_shared_storage_enabled")
internal val SANDBOX_MIRROR = stringPreferencesKey("sandbox_mirror")
internal const val DEFAULT_COLOR_SCHEME = "FOREST"
internal const val DEFAULT_SCHEME_STYLE = "TONAL_SPOT"
internal const val DEFAULT_DYNAMIC_COLOR = false

internal val THEME_MODE = stringPreferencesKey("theme_mode")
internal val AMOLED_ENABLED = booleanPreferencesKey("amoled_enabled")
internal val COLOR_SCHEME = stringPreferencesKey("color_scheme")
internal val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
internal val BLUR_EFFECTS_ENABLED = booleanPreferencesKey("blur_effects_enabled")
internal val REDUCE_MOTION = booleanPreferencesKey("reduce_motion")
internal val MESSAGE_NAVIGATION = booleanPreferencesKey("message_navigation")
internal val STICK_TO_BOTTOM = booleanPreferencesKey("stick_to_bottom")
internal val PARSE_INLINE_DOLLAR_MATH = booleanPreferencesKey("parse_inline_dollar_math")
internal val AUTO_WRAP_CODE_BLOCKS = booleanPreferencesKey("auto_wrap_code_blocks")
internal val HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
internal val DETAILED_TOKEN_USAGE = booleanPreferencesKey("detailed_token_usage")
internal val TOOL_CALL_DISPLAY_MODE = stringPreferencesKey("tool_call_display_mode")
internal val THINKING_SEGMENT_DISPLAY_MODE = stringPreferencesKey("thinking_segment_display_mode")
internal val AUTO_EXPAND_ACTIVE_GROUP = booleanPreferencesKey("auto_expand_active_group")
internal val SCHEME_STYLE = stringPreferencesKey("scheme_style")
internal val FONT_PREFERENCE = stringPreferencesKey("font_preference")
internal val CUSTOM_FONT_PATH = stringPreferencesKey("custom_font_path")
internal val CUSTOM_FONT_NAME = stringPreferencesKey("custom_font_name")
internal val FIRST_LAUNCH_TIME = longPreferencesKey("first_launch_time")
internal val ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
internal val DISPLAYED_SUBMISSION_MESSAGES = stringSetPreferencesKey("displayed_submission_messages")
internal val RATING_PROMPT_SUBMITTED = booleanPreferencesKey("rating_prompt_submitted")
internal val RATING_PROMPT_DISMISSED = booleanPreferencesKey("rating_prompt_dismissed")
internal val SHOW_DOCUMENTATION_FAB = booleanPreferencesKey("show_documentation_fab")
/** Device-local Developer feature gates. Intentionally excluded from portable settings archives. */
internal val DEVELOPER_OPTIONS_ENABLED = booleanPreferencesKey("developer_options_enabled")
internal val DEBUG_MODEL_ENABLED = booleanPreferencesKey("debug_model_enabled")
internal val VOICE_PHASE_LABEL_ENABLED = booleanPreferencesKey("voice_phase_label_enabled")
internal val TOTAL_MESSAGES_SENT = intPreferencesKey("total_messages_sent")
internal val DEFAULT_TEMPERATURE = stringPreferencesKey("default_temperature")
internal val DEFAULT_MAX_TOKENS = intPreferencesKey("default_max_tokens")
internal val DEFAULT_TOP_P = stringPreferencesKey("default_top_p")
internal val DEFAULT_FREQUENCY_PENALTY = stringPreferencesKey("default_frequency_penalty")
internal val DEFAULT_PRESENCE_PENALTY = stringPreferencesKey("default_presence_penalty")
internal val CONVERSATION_SETTINGS_JSON = stringPreferencesKey("conversation_settings_json")
// ── Auto Backup ───────────────────────────────────────────
internal val AUTO_BACKUP_ENABLED = booleanPreferencesKey("auto_backup_enabled")
internal val AUTO_BACKUP_PERIOD_HOURS = intPreferencesKey("auto_backup_period_hours")
internal val AUTO_BACKUP_CATEGORIES = stringPreferencesKey("auto_backup_categories")
internal val AUTO_BACKUP_DIRECTORY = stringPreferencesKey("auto_backup_directory")
internal val AUTO_DELETE_ENABLED = booleanPreferencesKey("auto_delete_enabled")
internal val AUTO_DELETE_PERIOD_HOURS = intPreferencesKey("auto_delete_period_hours")
internal val LAST_BACKUP_TIMESTAMP = longPreferencesKey("last_backup_timestamp")
internal val LAST_MODELS_FETCH_FINGERPRINT = stringPreferencesKey("last_models_fetch_fingerprint")

/** Persist the retired display value before any Settings flow is published. */
internal val toolCallDisplayModeMigration = object : DataMigration<Preferences> {
    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        currentData[TOOL_CALL_DISPLAY_MODE] == "compact"

    override suspend fun migrate(currentData: Preferences): Preferences =
        if (shouldMigrate(currentData)) {
            currentData.toMutablePreferences().apply {
                this[TOOL_CALL_DISPLAY_MODE] = ToolCallDisplayModes.GROUPED_TIMELINE
            }
        } else {
            currentData
        }

    override suspend fun cleanUp() = Unit
}
