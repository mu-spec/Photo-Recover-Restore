package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.VolumeState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 3 identity substrate: cross-source claim registry (FR-21-safe),
 * active-index pure rules, and volume-root derivation. Distinct files
 * with identical bytes must keep distinct identities; only the *same
 * item* rediscovered via another plane is suppressed.
 */
class WalkIdentityRegistryTest {

    @Test
    fun firstClaimWinsRestSilentlyLose() {
        val registry = WalkIdentityRegistry()
        registry.beginSession("s1")
        val keys = setOf(WalkIdentityRegistry.pathKey("/a/b.jpg"))
        assertTrue(registry.tryClaim(keys))
        assertFalse(registry.tryClaim(keys))
        assertTrue(registry.isClaimed(WalkIdentityRegistry.pathKey("/a/b.jpg")))
    }

    @Test
    fun multiKeyClaimIsAtomic() {
        val registry = WalkIdentityRegistry()
        registry.beginSession("s1")
        assertTrue(
            registry.tryClaim(
                setOf(
                    WalkIdentityRegistry.pathKey("/a/b.jpg"),
                    WalkIdentityRegistry.mediaKey("content://x/1"),
                ),
            ),
        )
        // A later claim sharing only the media key loses entirely and
        // must not partially claim its path key.
        assertFalse(
            registry.tryClaim(
                setOf(
                    WalkIdentityRegistry.pathKey("/other/c.jpg"),
                    WalkIdentityRegistry.mediaKey("content://x/1"),
                ),
            ),
        )
        assertFalse(registry.isClaimed(WalkIdentityRegistry.pathKey("/other/c.jpg")))
    }

    @Test
    fun distinctIdenticalContentFilesKeepSeparateIdentities() {
        // FR-21: identical bytes, different files — both publish. Their
        // identity keys differ, so both claims succeed.
        val registry = WalkIdentityRegistry()
        registry.beginSession("s1")
        assertTrue(registry.tryClaim(setOf(WalkIdentityRegistry.pathKey("/dcim/a.jpg"))))
        assertTrue(registry.tryClaim(setOf(WalkIdentityRegistry.pathKey("/dcim/b.jpg"))))
    }

    @Test
    fun newSessionResetsClaims() {
        val registry = WalkIdentityRegistry()
        val keys = setOf(WalkIdentityRegistry.pathKey("/a/b.jpg"))
        registry.beginSession("s1")
        assertTrue(registry.tryClaim(keys))
        registry.beginSession("s2")
        assertTrue(registry.tryClaim(keys))
    }

    @Test
    fun emptyClaimNeverSucceeds() {
        val registry = WalkIdentityRegistry()
        registry.beginSession("s1")
        assertFalse(registry.tryClaim(emptySet()))
    }
}

class ActiveIndexLogicTest {

    @Test
    fun indexableVolumesMirrorQueryableRule() {
        val primary = TestFixtures.volume(
            volumeId = "primary",
            mediaStoreIndexed = true,
            state = VolumeState.MOUNTED,
        )
        val unindexed = TestFixtures.volume(
            volumeId = "usb",
            isPrimary = false,
            isRemovable = true,
            mediaStoreIndexed = false,
            state = VolumeState.MOUNTED,
        )
        val unmounted = TestFixtures.volume(
            volumeId = "sd",
            isPrimary = false,
            isRemovable = true,
            mediaStoreIndexed = true,
            state = VolumeState.UNMOUNTED,
        )
        // Legacy levels (API 24-28) report no MediaStore volume name.
        val unnamed = app.photorecovery.photo_recovery.engine.model.StorageVolumeInfo(
            volumeId = "legacy",
            mediaStoreVolumeName = null,
            label = "Primary storage",
            isPrimary = true,
            isRemovable = false,
            isEmulated = true,
            state = VolumeState.MOUNTED,
            mediaStoreIndexed = true,
            fileSystemReadable = true,
            safGranted = false,
        )
        assertEquals(
            listOf(primary),
            ActiveMediaIndexLogic.indexableVolumes(listOf(primary, unindexed, unmounted, unnamed)),
        )
    }

    @Test
    fun thumbnailTieNeedsNameAndDominatingDimensions() {
        val index = ActiveMediaIndex(
            byName = mapOf(
                "img_1.jpg" to listOf(
                    ActiveEntry(
                        contentUri = "content://x/1",
                        widthPx = 4000,
                        heightPx = 3000,
                        displayNameLower = "img_1.jpg",
                    ),
                ),
            ),
        )
        // Same name, thumbnail-sized file: tied to the active original.
        assertTrue(index.thumbnailTiedToActive("img_1.jpg", 240))
        // Larger than the tie cap: not a thumbnail of it.
        assertFalse(index.thumbnailTiedToActive("img_1.jpg", 1024))
        // Unknown name: no evidence, no tie.
        assertFalse(index.thumbnailTiedToActive("img_2.jpg", 240))
    }

    @Test
    fun thumbnailTieNeedsDimensionEvidence() {
        val index = ActiveMediaIndex(
            byName = mapOf(
                "img_1.jpg" to listOf(
                    ActiveEntry(contentUri = "content://x/1", displayNameLower = "img_1.jpg"),
                ),
            ),
        )
        assertFalse(index.thumbnailTiedToActive("img_1.jpg", 240))
    }

    @Test
    fun pathIdentityUsesCanonicalForm() {
        val index = ActiveMediaIndex(paths = setOf("/storage/emulated/0/DCIM/a.jpg"))
        assertTrue(index.isActivePath("/storage/emulated/0/DCIM/a.jpg"))
        assertFalse(index.isActivePath("/storage/emulated/0/DCIM/b.jpg"))
    }
}

class VolumeRootsLogicTest {

    @Test
    fun stripsAppSpecificSuffix() {
        assertEquals(
            "/storage/emulated/0",
            AndroidVolumeRoots.rootFromAppSpecificDir(
                "/storage/emulated/0/Android/data/app.photorecovery/files",
            ),
        )
        assertEquals(
            "/storage/1234-5678",
            AndroidVolumeRoots.rootFromAppSpecificDir(
                "/storage/1234-5678/Android/data/com.example/files/docs",
            ),
        )
    }

    @Test
    fun rejectsNonAppSpecificPaths() {
        assertNull(
            AndroidVolumeRoots.rootFromAppSpecificDir("/storage/emulated/0/DCIM/camera"),
        )
        assertNull(
            AndroidVolumeRoots.rootFromAppSpecificDir(
                "/storage/emulated/0/Android/data/app.photorecovery/cache",
            ),
        )
        assertNull(AndroidVolumeRoots.rootFromAppSpecificDir("/storage/emulated/0"))
    }

    @Test
    fun safDocumentPathSegments() {
        assertEquals(
            listOf("DCIM", ".thumbnails"),
            SafTreeWalker.docPathSegments("primary:DCIM/.thumbnails"),
        )
        assertEquals(
            listOf("Pictures", "x.jpg"),
            SafTreeWalker.docPathSegments("1234-5678:Pictures/x.jpg"),
        )
        assertTrue(SafTreeWalker.docPathSegments(null).isEmpty())
        assertTrue(SafTreeWalker.docPathSegments("primary:").isEmpty())
    }

    @Test
    fun safVolumeIdMapping() {
        assertEquals("primary", SafTreeWalker.volumeIdFor("x", "primary:DCIM"))
        assertEquals("1234-5678", SafTreeWalker.volumeIdFor("x", "1234-5678:DCIM"))
        assertEquals("fallback", SafTreeWalker.volumeIdFor("fallback", null))
    }

    @Test
    fun androidDataPruning() {
        assertTrue(
            LegacyTreeWalker.isAndroidDataOrObb(listOf("android", "data", "com.x")),
        )
        assertTrue(LegacyTreeWalker.isAndroidDataOrObb(listOf("android", "obb")))
        assertFalse(
            LegacyTreeWalker.isAndroidDataOrObb(listOf("android", "media", "com.x")),
        )
        assertFalse(LegacyTreeWalker.isAndroidDataOrObb(listOf("dcim", "data")))
    }

    @Test
    fun restoredOutputDenyPrefixes() {
        val deny = AndroidVolumeRoots.RESTORED_OUTPUT_PREFIXES_LOWER
        assertTrue(LegacyTreeWalker.isDenied(listOf("pictures", "file recovery"), deny))
        assertTrue(
            LegacyTreeWalker.isDenied(listOf("pictures", "file recovery", "sub"), deny),
        )
        assertFalse(LegacyTreeWalker.isDenied(listOf("pictures", "camera"), deny))
        assertFalse(LegacyTreeWalker.isDenied(listOf("pictures"), deny))
    }
}
