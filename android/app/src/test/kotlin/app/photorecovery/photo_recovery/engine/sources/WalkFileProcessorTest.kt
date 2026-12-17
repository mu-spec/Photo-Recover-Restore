package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ContentValidation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Phase 3 publication pipeline over real temp files: magic sniffing runs
 * on the actual bytes (extensionless files judged by content), while the
 * full validator is faked with measured facts — exactly the seam the
 * production wiring uses. Every scenario asserts both the published
 * candidate shape *and* the diagnostic counters, so silent drops or
 * silent promotions cannot slip through.
 */
class WalkFileProcessorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun jpegBytes(width: Int = 4000, height: Int = 3000): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08,
        (height shr 8).toByte(), height.toByte(),
        (width shr 8).toByte(), width.toByte(),
        0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
    ) + ByteArray(16)

    private class FakeValidator(
        private val results: Map<String, ContentValidation>,
    ) : CandidateContentValidator {
        var calls = 0
        override fun validate(locatorUri: String): ContentValidation {
            calls++
            return results[locatorUri]
                ?: ContentValidation(ValidationStatus.INVALID_STRUCTURE, FailureReason.IO_ERROR)
        }
    }

    private fun valid(
        width: Int = 4000,
        height: Int = 3000,
        size: Long,
        sha: String = "a".repeat(64),
    ) = ContentValidation(
        status = ValidationStatus.VALID,
        failureReason = FailureReason.NONE,
        format = ImageFormat.JPEG,
        widthPx = width,
        heightPx = height,
        sizeBytes = size,
        sha256 = sha,
    )

    private fun tempPhoto(name: String, bytes: ByteArray = jpegBytes()): File {
        val dir = tmp.newFolder()
        return File(dir, name).apply { writeBytes(bytes) }
    }

    private fun item(
        file: File,
        segments: List<String>,
        inNomediaDir: Boolean = false,
        hasUsableExtension: Boolean = true,
        keys: Set<String>? = null,
        declaredSize: Long = file.length(),
    ) = WalkItem(
        identityKeys = keys ?: setOf(
            WalkIdentityRegistry.pathKey(LegacyTreeWalker.canonicalOf(file)),
        ),
        locatorKind = LocatorKind.FILE_PATH,
        locatorUri = file.absolutePath,
        volumeId = "primary",
        isRemovableVolume = false,
        displayName = file.name,
        declaredSizeBytes = declaredSize,
        lastModifiedMs = 1_700_000_000_000L,
        pathSegmentsLower = segments,
        inNomediaDir = inNomediaDir,
        hasUsableExtension = hasUsableExtension,
        canonicalPathForIndex = LegacyTreeWalker.canonicalOf(file),
        opener = { file.inputStream() },
    )

    private class Harness(
        val counters: WalkCounters = WalkCounters("test-source"),
        val registry: WalkIdentityRegistry = WalkIdentityRegistry().apply {
            beginSession("session-1")
        },
        val published: MutableList<RecoveryCandidate> = mutableListOf(),
    ) {
        fun processor(
            kind: WalkSourceKind,
            fileValidator: CandidateContentValidator,
            uriValidator: CandidateContentValidator = fileValidator,
            index: ActiveMediaIndex = ActiveMediaIndex(),
            budgets: WalkBudgets = WalkBudgets(),
        ) = WalkFileProcessor(
            sourceKind = kind,
            sourceId = "test-source",
            sessionId = "session-1",
            budgets = budgets,
            counters = counters,
            activeIndex = SharedActiveMediaIndex { index },
            identityRegistry = registry,
            fileValidator = fileValidator,
            uriValidator = uriValidator,
            clock = { 1000L },
        )

        fun process(processor: WalkFileProcessor, item: WalkItem) = runBlocking {
            processor.process(item) { published.add(it) }
        }
    }

    @Test
    fun hiddenExtensionlessFilePublishesAsE3ByBytes() {
        val file = tempPhoto("IMG_0009")
        val validator = FakeValidator(mapOf(file.absolutePath to valid(size = file.length())))
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.HIDDEN_SURVIVORS, validator)

        harness.process(
            processor,
            item(file, listOf("dcim", ".hidden"), hasUsableExtension = false),
        )

        assertEquals(1, harness.published.size)
        val candidate = harness.published.single()
        assertEquals(RecoveryClass.POSSIBLE_SURVIVING_COPY, candidate.recoveryClass)
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, candidate.evidenceTier)
        assertEquals(QualityClass.FULL_SIZE, candidate.qualityClass)
        assertEquals(LocatorKind.FILE_PATH, candidate.locatorKind)
        assertEquals(SourceDomain.GALLERY_CAMERA, candidate.domain)
        assertEquals(RestorationEligibility.INELIGIBLE, candidate.restorationEligibility)
        assertTrue(candidate.previewAvailable)
        assertEquals(1, harness.counters.published)
        assertEquals(1, harness.counters.survivingCopiesValidated)
        assertEquals(1, harness.counters.hiddenArtifactsValidated)
        assertEquals(0, harness.counters.thumbnailArtifactsValidated)
    }

    @Test
    fun nomediaDirectoryPublishesAsSurvivingCopyNotDeleted() {
        val file = tempPhoto("old.jpg")
        val validator = FakeValidator(mapOf(file.absolutePath to valid(size = file.length())))
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.HIDDEN_SURVIVORS, validator)

        harness.process(processor, item(file, listOf("download"), inNomediaDir = true))

        val candidate = harness.published.single()
        // .nomedia hides from MediaStore; it is NOT deletion evidence.
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, candidate.evidenceTier)
        assertEquals(SourceDomain.DOWNLOADS_SAVED, candidate.domain)
    }

    @Test
    fun ordinaryVisibleFileWithoutCoverageIsRejected() {
        val file = tempPhoto("IMG_1.jpg")
        val validator = FakeValidator(mapOf(file.absolutePath to valid(size = file.length())))
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.HIDDEN_SURVIVORS, validator)

        harness.process(processor, item(file, listOf("dcim", "camera")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.rejectedOrdinary)
        assertEquals(1, harness.counters.recordsInspected)
    }

    @Test
    fun ordinaryVisibleFileIsRejectedEvenWithCoverage() {
        // Phase 4 correction: even a complete active-media index cannot
        // qualify an ordinary visible file — absence from MediaStore
        // proves nothing, so STANDARD locations always reject.
        val file = tempPhoto("IMG_1.jpg")
        val validator = FakeValidator(mapOf(file.absolutePath to valid(size = file.length())))
        val harness = Harness()
        val processor = harness.processor(
            WalkSourceKind.HIDDEN_SURVIVORS,
            validator,
            index = ActiveMediaIndex(coveredVolumeIds = setOf("primary")),
        )

        harness.process(processor, item(file, listOf("dcim", "camera")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.rejectedOrdinary)
    }

    @Test
    fun activePathIsExcludedNeverPublished() {
        val file = tempPhoto("IMG_1.jpg")
        val canonical = LegacyTreeWalker.canonicalOf(file)
        val validator = FakeValidator(mapOf(file.absolutePath to valid(size = file.length())))
        val harness = Harness()
        val processor = harness.processor(
            WalkSourceKind.HIDDEN_SURVIVORS,
            validator,
            index = ActiveMediaIndex(
                paths = setOf(canonical),
                coveredVolumeIds = setOf("primary"),
            ),
        )

        harness.process(processor, item(file, listOf("dcim", "camera")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.activeMediaExcluded)
    }

    @Test
    fun identicalBytesToActiveCopyAreExcluded() {
        val file = tempPhoto("copy.jpg")
        val sha = "d".repeat(64)
        val fileValidator = FakeValidator(
            mapOf(file.absolutePath to valid(size = file.length(), sha = sha)),
        )
        val uriValidator = FakeValidator(
            mapOf("content://media/images/7" to valid(size = file.length(), sha = sha)),
        )
        val index = ActiveMediaIndex(
            bySize = mapOf(
                file.length() to listOf(
                    ActiveEntry(contentUri = "content://media/images/7", sizeBytes = file.length()),
                ),
            ),
            coveredVolumeIds = setOf("primary"),
        )
        val harness = Harness()
        val processor = harness.processor(
            WalkSourceKind.HIDDEN_SURVIVORS,
            fileValidator,
            uriValidator = uriValidator,
            index = index,
        )

        harness.process(processor, item(file, listOf("dcim", ".hidden")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.activeMediaExcluded)
        assertTrue(harness.counters.activeHashChecks >= 1)
    }

    @Test
    fun tinyAssetLookingImageIsFiltered() {
        val file = tempPhoto("app_icon.png", jpegBytes(128, 128))
        val validator = FakeValidator(
            mapOf(file.absolutePath to valid(width = 128, height = 128, size = file.length())),
        )
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.HIDDEN_SURVIVORS, validator)

        harness.process(processor, item(file, listOf("dcim", ".hidden")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.filteredIrrelevant)
    }

    @Test
    fun corruptBytesAreInvalidNotPublished() {
        val file = tempPhoto("broken.jpg", "definitely not a jpeg.........".toByteArray())
        val validator = FakeValidator(mapOf(file.absolutePath to valid(size = file.length())))
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.HIDDEN_SURVIVORS, validator)

        harness.process(processor, item(file, listOf("dcim", ".hidden")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.invalidOrInaccessible)
        assertEquals(0, validator.calls) // sniff rejected before validation
    }

    @Test
    fun oversizedFileIsCountedInvalidWithoutValidation() {
        val file = tempPhoto("huge.jpg")
        val validator = FakeValidator(mapOf(file.absolutePath to valid(size = file.length())))
        val harness = Harness()
        val processor = harness.processor(
            WalkSourceKind.HIDDEN_SURVIVORS,
            validator,
            budgets = WalkBudgets(maxFileBytes = 8L),
        )

        harness.process(
            processor,
            item(file, listOf("dcim", ".hidden"), declaredSize = 100L),
        )

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.invalidOrInaccessible)
        assertEquals(0, validator.calls)
    }

    @Test
    fun sameItemRediscoveryReachesCoordinatorAndDistinctIdenticalBytesStaySeparate() {
        val first = tempPhoto("first.jpg")
        val second = tempPhoto("second.jpg")
        val sha = "e".repeat(64)
        val results = mutableMapOf(
            first.absolutePath to valid(size = first.length(), sha = sha),
            second.absolutePath to valid(size = second.length(), sha = sha),
        )
        val validator = FakeValidator(results)
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.HIDDEN_SURVIVORS, validator)
        val firstItem = item(first, listOf("dcim", ".hidden"))
        val secondItem = item(second, listOf("dcim", ".hidden"))

        harness.process(processor, firstItem)
        // Same identity and same bytes, but stronger measured dimensions:
        // revalidation must reach coordinator reconciliation instead of
        // being hidden by an early identity/cache hit. The unchanged hash
        // keeps the content-group assertion semantically valid.
        results[first.absolutePath] = valid(
            width = 5000,
            height = 4000,
            size = first.length(),
            sha = sha,
        )
        harness.process(processor, firstItem)
        harness.process(processor, secondItem) // distinct file, original bytes

        assertEquals(3, harness.published.size)
        assertEquals(5000, harness.published[1].widthPx)
        assertEquals(
            harness.published[0].candidateId,
            harness.published[1].candidateId,
        )
        assertEquals(0, harness.counters.identityDuplicatesSuppressed)
        assertEquals(1, harness.counters.identicalContentExtraCopies)
        // Both kept candidates share the presentation group (FR-21).
        assertEquals(
            harness.published[0].exactDuplicateGroupId,
            harness.published[1].exactDuplicateGroupId,
        )
        // Rediscovery of the same canonical file keeps its stable ID; the
        // distinct file with identical bytes remains independently addressable.
        assertEquals(
            harness.published[0].candidateId,
            harness.published[1].candidateId,
        )
        assertTrue(
            harness.published[0].candidateId != harness.published[2].candidateId,
        )
    }

    @Test
    fun thumbnailStorePublishesE4AtMeasuredSize() {
        val file = tempPhoto("1700000000001", jpegBytes(320, 240))
        val validator = FakeValidator(
            mapOf(
                file.absolutePath to valid(
                    width = 320, height = 240, size = file.length(), sha = "f".repeat(64),
                ),
            ),
        )
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.THUMBNAIL_STORES, validator)

        harness.process(
            processor,
            item(file, listOf("dcim", ".thumbnails"), hasUsableExtension = false),
        )

        val candidate = harness.published.single()
        assertEquals(RecoveryClass.CACHED_OR_THUMBNAIL, candidate.recoveryClass)
        assertEquals(EvidenceTier.E4_THUMBNAIL_QUALITY, candidate.evidenceTier)
        assertEquals(QualityClass.THUMBNAIL_SIZE, candidate.qualityClass)
        assertEquals(320, candidate.widthPx)
        assertEquals(SourceDomain.CACHE_THUMBNAILS, candidate.domain)
        assertEquals(1, harness.counters.thumbnailArtifactsValidated)
        assertEquals(0, harness.counters.survivingCopiesValidated)
    }

    @Test
    fun thumbnailOfActiveOriginalIsExcluded() {
        val file = tempPhoto("IMG_0001.jpg", jpegBytes(320, 240))
        val validator = FakeValidator(
            mapOf(
                file.absolutePath to valid(
                    width = 320, height = 240, size = file.length(), sha = "1".repeat(64),
                ),
            ),
        )
        val index = ActiveMediaIndex(
            byName = mapOf(
                "img_0001.jpg" to listOf(
                    ActiveEntry(
                        contentUri = "content://media/images/9",
                        widthPx = 4000,
                        heightPx = 3000,
                        displayNameLower = "img_0001.jpg",
                    ),
                ),
            ),
        )
        val harness = Harness()
        val processor = harness.processor(
            WalkSourceKind.THUMBNAIL_STORES, validator, index = index,
        )

        harness.process(processor, item(file, listOf("dcim", ".thumbnails")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.activeMediaExcluded)
    }

    @Test
    fun cacheProvenancePublishesE4InCacheSource() {
        val file = tempPhoto("blob123", jpegBytes(800, 600))
        val validator = FakeValidator(
            mapOf(
                file.absolutePath to valid(
                    width = 800, height = 600, size = file.length(), sha = "2".repeat(64),
                ),
            ),
        )
        val harness = Harness()
        val processor = harness.processor(WalkSourceKind.CACHE_SURVIVORS, validator)

        harness.process(
            processor,
            item(file, listOf("android", "media", "cache"), hasUsableExtension = false),
        )

        val candidate = harness.published.single()
        assertEquals(RecoveryClass.CACHED_OR_THUMBNAIL, candidate.recoveryClass)
        assertEquals(EvidenceTier.E4_THUMBNAIL_QUALITY, candidate.evidenceTier)
        assertEquals(QualityClass.FULL_SIZE, candidate.qualityClass)
        assertEquals(1, harness.counters.thumbnailArtifactsValidated)
        assertFalse(harness.published.single().qualityClass == QualityClass.UNKNOWN)
    }
}
