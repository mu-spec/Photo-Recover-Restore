package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.validation.ContentValidation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ActiveMediaIndexFreshnessTest {

    @Test
    fun repeatedActiveRowComparisonReReadsCurrentHashInsteadOfUsingStaleUriCache() {
        val index = ActiveMediaIndex(
            bySize = mapOf(
                128L to listOf(ActiveEntry(contentUri = "content://active/1", sizeBytes = 128L)),
            ),
        )
        var currentHash = "a".repeat(64)
        var reads = 0
        val validator = app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator {
            reads++
            ContentValidation(
                status = ValidationStatus.VALID,
                failureReason = FailureReason.NONE,
                sizeBytes = 128L,
                sha256 = currentHash,
            )
        }

        assertTrue(index.hasActiveHashMatch(128L, "a".repeat(64), validator, 1))
        currentHash = "b".repeat(64)
        assertFalse(index.hasActiveHashMatch(128L, "a".repeat(64), validator, 1))
        assertTrue("both comparisons must read current evidence", reads == 2)
    }
}
