package app.photorecovery.photo_recovery.engine.volumes

import app.photorecovery.photo_recovery.engine.model.VolumeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [LegacyVolumeLogic]: the API 24–36 version matrix behind storage-volume
 * reporting, per official Android documentation:
 *  - [android.os.storage.StorageVolume.getUuid]        API 24+
 *  - [android.os.storage.StorageVolume.getDescription] API 24+
 *  - [android.os.storage.StorageVolume.isEmulated]     API 24+
 *  - [android.os.storage.StorageVolume.getDirectory]   API 30+
 *  - [android.os.storage.StorageVolume.getMediaStoreVolumeName] API 30+
 *  - [android.provider.MediaStore.getExternalVolumeNames]       API 29+
 */
class LegacyVolumeLogicTest {

    // -- API-level gates ---------------------------------------------------------

    @Test
    fun modernDirectoryApiGate() {
        assertFalse(LegacyVolumeLogic.usesModernDirectoryApi(24))
        assertFalse(LegacyVolumeLogic.usesModernDirectoryApi(28))
        assertFalse(LegacyVolumeLogic.usesModernDirectoryApi(29))
        assertTrue(LegacyVolumeLogic.usesModernDirectoryApi(30))
        assertTrue(LegacyVolumeLogic.usesModernDirectoryApi(36))
    }

    @Test
    fun uuidAvailableAtEverySupportedLevel() {
        // getUuid() exists since API 24 — must NOT be gated to modern levels.
        assertEquals("ABCD-1234", LegacyVolumeLogic.volumeUuid("ABCD-1234"))
        assertEquals("1A2B-3C4D", LegacyVolumeLogic.volumeUuid("1A2B-3C4D"))
        assertNull(LegacyVolumeLogic.volumeUuid(null))
        assertNull(LegacyVolumeLogic.volumeUuid("  "))
    }

    @Test
    fun mediaStoreVolumeNameLevels() {
        // API 30+: platform value via getMediaStoreVolumeName().
        assertEquals(
            "external_primary",
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 30, apiName = "external_primary",
                isPrimary = true, volumeUuid = null,
            ),
        )
        assertEquals(
            "1A2B-3C4D",
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 34, apiName = "1A2B-3C4D",
                isPrimary = false, volumeUuid = "1A2B-3C4D",
            ),
        )
        assertNull(
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 34, apiName = null,
                isPrimary = true, volumeUuid = "ABCD-1234",
            ),
        )
        // API 29: derived the MediaStore way — primary constant, removable UUID.
        assertEquals(
            "external_primary",
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 29, apiName = null,
                isPrimary = true, volumeUuid = null,
            ),
        )
        assertEquals(
            "1A2B-3C4D",
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 29, apiName = null,
                isPrimary = false, volumeUuid = "1A2B-3C4D",
            ),
        )
        assertNull(
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 29, apiName = null,
                isPrimary = false, volumeUuid = null,
            ),
        )
        // API 24–28: single legacy external collection — NO per-volume name,
        // and no hardcoded "external_primary" collection claim.
        assertNull(
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 28, apiName = "external_primary",
                isPrimary = true, volumeUuid = "ABCD-1234",
            ),
        )
        assertNull(
            LegacyVolumeLogic.mediaStoreVolumeName(
                sdkInt = 24, apiName = null,
                isPrimary = false, volumeUuid = "1A2B-3C4D",
            ),
        )
    }

    @Test
    fun labelsUsePlatformDescriptionWithGenericFallback() {
        // getDescription() exists since API 24: platform label wins everywhere.
        assertEquals(
            "Internal shared storage",
            LegacyVolumeLogic.volumeLabel("Internal shared storage", isPrimary = true),
        )
        assertEquals(
            "SD card",
            LegacyVolumeLogic.volumeLabel("SD card", isPrimary = false),
        )
        // Blank/absent descriptions fall back to generic, id-free labels.
        assertEquals(
            "Primary storage",
            LegacyVolumeLogic.volumeLabel(null, isPrimary = true),
        )
        assertEquals(
            "Removable storage",
            LegacyVolumeLogic.volumeLabel(" ", isPrimary = false),
        )
    }

    @Test
    fun emulatedFlagAvailableAtEverySupportedLevel() {
        // isEmulated() exists since API 24: platform value used directly.
        assertTrue(LegacyVolumeLogic.isEmulated(true))
        assertFalse(LegacyVolumeLogic.isEmulated(false))
        assertFalse(LegacyVolumeLogic.isEmulated(null))
    }

    // -- legacy discovery ----------------------------------------------------------

    @Test
    fun probeSelectionModernUsesVolumeDirectory() {
        assertEquals(
            "/storage/1A2B-3C4D",
            LegacyVolumeLogic.selectProbeDirPath(
                sdkInt = 34,
                isPrimary = false,
                modernPath = "/storage/1A2B-3C4D",
                legacyPrimaryPath = "/storage/emulated/0",
                secondaryAppDirPaths = listOf(
                    "/storage/emulated/0/Android/data/pkg/files",
                    "/storage/1A2B-3C4D/Android/data/pkg/files",
                ),
            ),
        )
    }

    @Test
    fun probeSelectionLegacyPrimaryUsesExternalStorageDirectory() {
        assertEquals(
            "/storage/emulated/0",
            LegacyVolumeLogic.selectProbeDirPath(
                sdkInt = 28,
                isPrimary = true,
                modernPath = null,
                legacyPrimaryPath = "/storage/emulated/0",
                secondaryAppDirPaths = listOf(
                    "/storage/emulated/0/Android/data/pkg/files",
                    "/storage/1A2B-3C4D/Android/data/pkg/files",
                ),
            ),
        )
    }

    @Test
    fun probeSelectionLegacyRemovableUsesSecondaryAppDir() {
        assertEquals(
            "/storage/1A2B-3C4D/Android/data/pkg/files",
            LegacyVolumeLogic.selectProbeDirPath(
                sdkInt = 26,
                isPrimary = false,
                modernPath = null,
                legacyPrimaryPath = "/storage/emulated/0",
                secondaryAppDirPaths = listOf(
                    "/storage/emulated/0/Android/data/pkg/files",
                    "/storage/1A2B-3C4D/Android/data/pkg/files",
                ),
            ),
        )
        // No secondary directory exists: probe is null (never fabricated).
        assertNull(
            LegacyVolumeLogic.selectProbeDirPath(
                sdkInt = 28,
                isPrimary = false,
                modernPath = null,
                legacyPrimaryPath = "/storage/emulated/0",
                secondaryAppDirPaths = listOf("/storage/emulated/0/Android/data/pkg/files"),
            ),
        )
    }

    // -- indexed / readable ----------------------------------------------------------

    @Test
    fun mediaStoreIndexedRules() {
        // API 30+: indexed iff platform reports a name and volume mounted.
        assertTrue(
            LegacyVolumeLogic.mediaStoreIndexed(30, VolumeState.MOUNTED, "external_primary", null),
        )
        assertFalse(
            LegacyVolumeLogic.mediaStoreIndexed(30, VolumeState.MOUNTED, null, null),
        )
        assertFalse(
            LegacyVolumeLogic.mediaStoreIndexed(30, VolumeState.UNMOUNTED, "1A2B-3C4D", null),
        )
        // API 29: derived name must appear in getExternalVolumeNames() set.
        assertTrue(
            LegacyVolumeLogic.mediaStoreIndexed(
                29, VolumeState.MOUNTED, "external_primary",
                setOf("external_primary", "1A2B-3C4D"),
            ),
        )
        assertFalse(
            LegacyVolumeLogic.mediaStoreIndexed(
                29, VolumeState.MOUNTED, "1A2B-3C4D",
                setOf("external_primary"),
            ),
        )
        // API 29 with failed enumeration: fall back to derived-name presence.
        assertTrue(
            LegacyVolumeLogic.mediaStoreIndexed(29, VolumeState.MOUNTED, "1A2B-3C4D", null),
        )
        assertFalse(
            LegacyVolumeLogic.mediaStoreIndexed(
                29, VolumeState.UNMOUNTED, "external_primary",
                setOf("external_primary"),
            ),
        )
        // API 24–28: legacy external collection indexes mounted volumes.
        assertTrue(
            LegacyVolumeLogic.mediaStoreIndexed(28, VolumeState.MOUNTED, null, null),
        )
        assertTrue(
            LegacyVolumeLogic.mediaStoreIndexed(24, VolumeState.MOUNTED_READ_ONLY, null, null),
        )
        assertFalse(
            LegacyVolumeLogic.mediaStoreIndexed(28, VolumeState.REMOVED, null, null),
        )
    }

    @Test
    fun legacyFileSystemReadableMatrix() {
        // The API 28 field case: grant + mounted + readable probe => readable.
        assertTrue(
            LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = true,
                state = VolumeState.MOUNTED,
                probeReadable = true,
            ),
        )
        // No probe available: grant + mounted still proves readability.
        assertTrue(
            LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = true,
                state = VolumeState.MOUNTED,
                probeReadable = null,
            ),
        )
        // Failed probe is respected even under a grant.
        assertFalse(
            LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = true,
                state = VolumeState.MOUNTED,
                probeReadable = false,
            ),
        )
        // No grant: never readable via the legacy plane (SAF/MediaStore are
        // separate flags and must not leak into this one).
        assertFalse(
            LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = false,
                state = VolumeState.MOUNTED,
                probeReadable = true,
            ),
        )
        // Unmounted/removed: never readable.
        assertFalse(
            LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = true,
                state = VolumeState.UNMOUNTED,
                probeReadable = true,
            ),
        )
        assertFalse(
            LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = true,
                state = VolumeState.REMOVED,
                probeReadable = null,
            ),
        )
        // Read-only mount with grant + probe: readable.
        assertTrue(
            LegacyVolumeLogic.legacyFileSystemReadable(
                hasLegacyGrant = true,
                state = VolumeState.MOUNTED_READ_ONLY,
                probeReadable = true,
            ),
        )
    }

    @Test
    fun isMountedStates() {
        assertTrue(LegacyVolumeLogic.isMounted(VolumeState.MOUNTED))
        assertTrue(LegacyVolumeLogic.isMounted(VolumeState.MOUNTED_READ_ONLY))
        assertFalse(LegacyVolumeLogic.isMounted(VolumeState.CHECKING))
        assertFalse(LegacyVolumeLogic.isMounted(VolumeState.UNKNOWN))
    }
}
