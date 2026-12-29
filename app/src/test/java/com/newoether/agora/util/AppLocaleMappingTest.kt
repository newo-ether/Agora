package com.newoether.agora.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppLocaleMappingTest {
    @Test fun supportedTagsKeepExistingRegionsScriptsAndSystemFallback() {
        for (tag in listOf("en", "es", "fr", "de", "ru", "pt-BR", "ja", "ko", "ar", "vi", "pl", "zh-Hant")) {
            assertEquals(tag, appLocaleFor(tag)?.toLanguageTag())
        }
        assertEquals("zh-CN", appLocaleFor("zh")?.toLanguageTag())
        for (other in listOf("system", "unknown", "pt", "")) assertNull(appLocaleFor(other))
    }
}
