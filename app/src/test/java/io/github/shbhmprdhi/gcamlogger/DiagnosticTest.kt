package io.github.shbhmprdhi.gcamlogger

import org.junit.Assert.*
import org.junit.Test

class DiagnosticTest {
    @Test fun planCoversKeyModes() {
        assertTrue(TestPlan.stock.any { it.contains("64 MP") })
        assertTrue(TestPlan.stock.any { it.contains("Slow motion") })
        assertTrue(TestPlan.stock.any { it.contains("RAW") })
        assertTrue(TestPlan.bsg.any { it.contains("32772") })
        assertTrue(TestPlan.bsg.any { it.contains("EIS off") })
        assertTrue(TestPlan.bsg.any { it.contains("EIS on") })
    }
    @Test fun redactionRetainsCameraEvents() {
        val sample = "camera 0 opened\nserialno=123456\nlatitude=1.2\nISO 100"
        val cleaned = Diagnostics.redact(sample)
        assertFalse(cleaned.contains("123456"))
        assertFalse(cleaned.contains("latitude=1.2"))
        assertTrue(cleaned.contains("camera 0 opened"))
        assertTrue(cleaned.contains("ISO 100"))
    }
}
