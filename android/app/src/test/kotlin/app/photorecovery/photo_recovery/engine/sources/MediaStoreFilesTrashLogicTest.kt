package app.photorecovery.photo_recovery.engine.sources

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 6 integrity corrections (§2): Files-trash evidence is the
 * row's OWN IS_TRASHED value, verified independently per row — the
 * query selection alone is never proof. Only the exact value 1 is
 * genuine system-trash evidence.
 */
class MediaStoreFilesTrashLogicTest {

    @Test
    fun onlyExactlyOneIsGenuineTrashEvidence() {
        assertTrue(MediaStoreFilesTrashSource.isGenuinelyTrashedValue(1))
        assertFalse(MediaStoreFilesTrashSource.isGenuinelyTrashedValue(0))
        assertFalse(MediaStoreFilesTrashSource.isGenuinelyTrashedValue(-1))
        assertFalse(MediaStoreFilesTrashSource.isGenuinelyTrashedValue(2))
        assertFalse(MediaStoreFilesTrashSource.isGenuinelyTrashedValue(null))
    }
}
