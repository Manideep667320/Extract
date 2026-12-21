package com.extract.whatsappcollector.core

import org.junit.Assert.assertEquals
import org.junit.Test

class TextNormalizerTest {

    @Test
    fun normalize_stripsBidiMarkersAndCollapsesWhitespace() {
        val raw = "\u200EInternship   Alert:\n  Apply\tby  Friday\u200F  https://example.com/jobs?id=1 "
        assertEquals(
            "Internship Alert: Apply by Friday https://example.com/jobs?id=1",
            TextNormalizer.normalize(raw)
        )
    }

    @Test
    fun normalize_blankReturnsEmpty() {
        assertEquals("", TextNormalizer.normalize("   \n\t  "))
    }
}
