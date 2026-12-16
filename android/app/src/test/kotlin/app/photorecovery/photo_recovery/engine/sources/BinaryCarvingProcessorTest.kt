package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.CandidateAccessibility
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ContentValidation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.CRC32

/**
 * Phase 4 carving processor over real temp containers with a faked
 * segment-validation seam: eligibility, active exclusion, cursor
 * behaviour, EXIF lane gating, budget disclosure and identity claims.
 * Counters are asserted in every scenario so nothing drops silently.
 */
class BinaryCarvingProcessorTest {

    @get:Rule
    val tmp = TemporaryFolder()

    // -- fixtures ---------------------------------------------------------------

    private fun u16be(v: Int) = byteArrayOf((v shr 8).toByte(), v.toByte())
    private fun u16le(v: Int) = byteArrayOf(v.toByte(), (v shr 8).toByte())
    private fun u32be(v: Long) = byteArrayOf(
        (v shr 24).toByte(), (v shr 16).toByte(), (v shr 8).toByte(), v.toByte(),
    )
    private fun u32le(v: Long) = byteArrayOf(
        v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte(),
    )

    private fun pngChunk(type: String, data: ByteArray): ByteArray {
        val typeBytes = type.toByteArray(Charsets.US_ASCII)
        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(data)
        return u32be(data.size.toLong()) + typeBytes + data + u32be(crc.value)
    }

    private fun png(width: Int = 4, height: Int = 3): ByteArray {
        val signature = byteArrayOf(
            0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        )
        val ihdr = u32be(width.toLong()) + u32be(height.toLong()) +
            byteArrayOf(8, 2, 0, 0, 0)
        return signature + pngChunk("IHDR", ihdr) +
            pngChunk("IDAT", byteArrayOf(0x78, 0x01, 0x02, 0x03)) +
            pngChunk("IEND", ByteArray(0))
    }

    /** EXIF APP1 payload (LE) whose IFD1 points at [thumbBytes]. */
    private fun exifApp1Payload(thumbBytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(
            byteArrayOf(
                'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(),
                'f'.code.toByte(), 0, 0,
            ),
        )
        out.write("II".toByteArray())
        out.write(u16le(42))
        out.write(u32le(8)) // IFD0 at 8
        // IFD0 (orientation=1), next=26.
        out.write(u16le(1))
        out.write(u16le(0x0112))
        out.write(u16le(3))
        out.write(u32le(1))
        out.write(u16le(1))
        out.write(byteArrayOf(0, 0))
        out.write(u32le(26))
        // IFD1 at 26: offset/length tags, thumbnail at TIFF 56.
        out.write(u16le(2))
        out.write(u16le(0x0201))
        out.write(u16le(4))
        out.write(u32le(1))
        out.write(u32le(56))
        out.write(u16le(0x0202))
        out.write(u16le(4))
        out.write(u32le(1))
        out.write(u32le(thumbBytes.size.toLong()))
        out.write(u32le(0))
        out.write(thumbBytes)
        return out.toByteArray()
    }

    private fun jpegSegment(marker: Int, payload: ByteArray): ByteArray =
        byteArrayOf(0xFF.toByte(), marker.toByte()) +
            u16be(payload.size + 2) + payload

    private fun sofSegment(width: Int, height: Int): ByteArray {
        val payload = byteArrayOf(8) + u16be(height) + u16be(width) +
            byteArrayOf(3, 1, 0x22, 0, 2, 0x11, 1, 3, 0x11, 1)
        return jpegSegment(0xC0, payload)
    }

    private fun jpegBytes(width: Int, height: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        out.write(sofSegment(width, height))
        out.write(jpegSegment(0xDA, byteArrayOf(3, 1, 0, 2, 0x11, 3, 0x11, 0, 0x3F, 0)))
        out.write(byteArrayOf(0x11, 0x22, 0xFF.toByte(), 0x00, 0x33))
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    /** JPEG host optionally carrying an EXIF thumbnail; offsets returned. */
    private data class HostJpeg(
        val bytes: ByteArray,
        val app1MarkerOffset: Long,
        val thumbAbsoluteOffset: Long,
        val thumbLength: Int,
    )

    private fun hostJpeg(
        width: Int = 160,
        height: Int = 120,
        thumb: ByteArray? = jpegBytes(16, 12),
        entropyBytes: Int = 0,
    ): HostJpeg {
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte())) // SOI at 0..1
        var app1Offset = -1L
        var thumbAbs = -1L
        if (thumb != null) {
            app1Offset = out.size().toLong()
            val payload = exifApp1Payload(thumb)
            out.write(jpegSegment(0xE1, payload))
            // Thumbnail payload offset: 6 (Exif prefix) + 56 (TIFF).
            thumbAbs = app1Offset + 4L + 62L
        }
        out.write(sofSegment(width, height))
        out.write(jpegSegment(0xDA, byteArrayOf(3, 1, 0, 2, 0x11, 3, 0x11, 0, 0x3F, 0)))
        out.write(byteArrayOf(0x11, 0x22, 0xFF.toByte(), 0x00, 0x33))
        if (entropyBytes > 0) out.write(ByteArray(entropyBytes) { 0x11 })
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return HostJpeg(
            bytes = out.toByteArray(),
            app1MarkerOffset = app1Offset,
            thumbAbsoluteOffset = thumbAbs,
            thumbLength = thumb?.size ?: 0,
        )
    }

    private fun junk(size: Int, seed: Int = 0x41): ByteArray =
        ByteArray(size) { (seed + it % 13).toByte() }

    // -- fakes ------------------------------------------------------------------

    private inner class FakeUriValidator(
        private val results: Map<String, ContentValidation>,
    ) : CandidateContentValidator {
        override fun validate(locatorUri: String): ContentValidation =
            results[locatorUri] ?: invalid()
    }

    private inner class FakeSegmentFactory(
        private val results: Map<Pair<Long, Long>, ContentValidation>,
    ) {
        val calls = mutableListOf<Pair<Long, Long>>()
        val factory: (ContainerByteSource, Long, Long) -> CandidateContentValidator =
            { _, offset, length ->
                calls += offset to length
                CandidateContentValidator { _ ->
                    results[offset to length] ?: invalid()
                }
            }
    }

    private fun invalid() = ContentValidation(
        ValidationStatus.INVALID_STRUCTURE, FailureReason.INVALID_IMAGE,
    )

    private fun validSegment(
        format: ImageFormat,
        width: Int,
        height: Int,
        size: Long,
        sha: String,
    ) = ContentValidation(
        status = ValidationStatus.VALID,
        failureReason = FailureReason.NONE,
        format = format,
        widthPx = width,
        heightPx = height,
        sizeBytes = size,
        sha256 = sha,
    )

    // This harness constructs the enclosing test's inner fake validators;
    // keep it inner so those fakes retain the correct test-instance owner.
    private inner class Harness(
        val counters: WalkCounters = WalkCounters("test-carving"),
        val registry: WalkIdentityRegistry = WalkIdentityRegistry().apply {
            beginSession("session-1")
        },
        val published: MutableList<RecoveryCandidate> = mutableListOf(),
    ) {
        fun processor(
            factory: FakeSegmentFactory,
            uriValidator: CandidateContentValidator = FakeUriValidator(emptyMap()),
            index: ActiveMediaIndex = ActiveMediaIndex(coveredVolumeIds = setOf("primary")),
            budgets: WalkBudgets = WalkBudgets(),
            carvingBudgets: CarvingBudgets = CarvingBudgets(),
            continuationStore: CarvingContinuationStore? = null,
            continueIncomplete: Boolean = false,
        ) = BinaryCarvingProcessor(
            sessionId = "session-1",
            sourceId = "test-carving",
            walkBudgets = budgets,
            carvingBudgets = carvingBudgets,
            counters = counters,
            activeIndex = SharedActiveMediaIndex { index },
            identityRegistry = registry,
            uriValidator = uriValidator,
            segmentValidatorFactory = factory.factory,
            clock = { 1000L },
            checkActive = {},
            continuationStore = continuationStore,
            continueIncomplete = continueIncomplete,
        )

        fun process(processor: BinaryCarvingProcessor, item: WalkItem) = runBlocking {
            processor.process(item) { published.add(it) }
        }
    }

    private fun tempContainer(name: String, bytes: ByteArray): File {
        val dir = tmp.newFolder()
        return File(dir, name).apply { writeBytes(bytes) }
    }

    private fun item(
        file: File,
        segments: List<String>,
        hasUsableExtension: Boolean = true,
        inNomediaDir: Boolean = false,
    ) = WalkItem(
        identityKeys = setOf(
            WalkIdentityRegistry.pathKey(LegacyTreeWalker.canonicalOf(file)),
        ),
        locatorKind = LocatorKind.FILE_PATH,
        locatorUri = file.absolutePath,
        volumeId = "primary",
        isRemovableVolume = false,
        displayName = file.name,
        declaredSizeBytes = file.length(),
        lastModifiedMs = 1_700_000_000_000L,
        pathSegmentsLower = segments,
        inNomediaDir = inNomediaDir,
        hasUsableExtension = hasUsableExtension,
        canonicalPathForIndex = LegacyTreeWalker.canonicalOf(file),
        opener = { file.inputStream() },
    )


    @Test
    fun signatureAttemptBudgetPersistsFirstUnprocessedSignature() {
        val firstPng = png(4, 3)
        val secondPng = png(5, 4)
        val firstOffset = 10L
        val secondOffset = firstOffset + firstPng.size + 10L
        // Carving intentionally ignores sub-256-byte containers. Keep this
        // continuation fixture above that eligibility floor.
        val bytes = junk(10) + firstPng + junk(10) + secondPng + junk(300)
        val file = tempContainer("attempt-budget.db", bytes)
        val factory = FakeSegmentFactory(
            mapOf(
                (firstOffset to firstPng.size.toLong()) to validSegment(
                    ImageFormat.PNG, 4, 3, firstPng.size.toLong(), "1".repeat(64),
                ),
                (secondOffset to secondPng.size.toLong()) to validSegment(
                    ImageFormat.PNG, 5, 4, secondPng.size.toLong(), "2".repeat(64),
                ),
            ),
        )
        val continuation = CarvingContinuationStore()
        val harness = Harness()
        val processor = harness.processor(
            factory,
            carvingBudgets = CarvingBudgets(maxSignatureAttemptsPerContainer = 1),
            continuationStore = continuation,
            continueIncomplete = true,
        )

        harness.process(processor, item(file, listOf("dcim", ".hidden")))

        assertEquals(1, harness.published.size)
        val state = continuation.peek(
            "ALL|primary|${LegacyTreeWalker.canonicalOf(file)}",
        )
        assertEquals(secondOffset, state?.nextOffset)
        assertTrue(firstOffset in state!!.processedOffsets)
        assertTrue(secondOffset !in state.processedOffsets)
        assertTrue(harness.counters.budgetLimitEvents > 0)
    }

    // -- scenarios --------------------------------------------------------------

    @Test
    fun embeddedPngInHiddenDbPublishesAsE3WithExactRange() {
        val pngBytes = png(4, 3)
        val container = junk(100) + pngBytes + junk(250)
        val file = tempContainer("gallery3d.db", container)
        val sha = "a".repeat(64)
        val factory = FakeSegmentFactory(
            mapOf((100L to pngBytes.size.toLong()) to
                validSegment(ImageFormat.PNG, 4, 3, pngBytes.size.toLong(), sha)),
        )
        val harness = Harness()
        val processor = harness.processor(factory)

        harness.process(processor, item(file, listOf("dcim", ".hidden")))

        assertEquals(1, harness.published.size)
        val candidate = harness.published.single()
        assertEquals(LocatorKind.EMBEDDED_IN_CONTAINER, candidate.locatorKind)
        assertEquals(file.absolutePath, candidate.hostLocatorUri)
        assertEquals(100L, candidate.containerOffset)
        assertEquals(pngBytes.size.toLong(), candidate.containerLength)
        assertEquals(ImageFormat.PNG, candidate.format)
        assertEquals(4, candidate.widthPx)
        assertEquals(3, candidate.heightPx)
        assertEquals(sha, candidate.sha256)
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, candidate.evidenceTier)
        assertEquals(RecoveryClass.POSSIBLE_SURVIVING_COPY, candidate.recoveryClass)
        assertEquals(RestorationEligibility.INELIGIBLE, candidate.restorationEligibility)
        assertEquals(1, harness.counters.containersDiscovered)
        assertEquals(1, harness.counters.containersInspected)
        assertEquals(container.size.toLong(), harness.counters.bytesScanned)
        assertEquals(1, harness.counters.signatureMatches)
        assertEquals(1, harness.counters.structurallyValidSegments)
        assertEquals(1, harness.counters.embeddedImagesValidated)
        assertEquals(1, harness.counters.published)
        assertEquals(1, harness.counters.survivingCopiesValidated)
    }

    @Test
    fun embeddedSegmentInThumbnailStorePublishesAsE4() {
        val pngBytes = png()
        val container = junk(20) + pngBytes + junk(300)
        val file = tempContainer("1876543210", container)
        val factory = FakeSegmentFactory(
            mapOf((20L to pngBytes.size.toLong()) to validSegment(
                ImageFormat.PNG, 4, 3, pngBytes.size.toLong(), "b".repeat(64),
            )),
        )
        val harness = Harness()

        harness.process(
            harness.processor(factory),
            item(
                file,
                listOf("dcim", ".thumbnails"),
                hasUsableExtension = false,
            ),
        )

        assertEquals(1, harness.published.size)
        val candidate = harness.published.single()
        assertEquals(EvidenceTier.E4_THUMBNAIL_QUALITY, candidate.evidenceTier)
        assertEquals(RecoveryClass.CACHED_OR_THUMBNAIL, candidate.recoveryClass)
        assertEquals(1, harness.counters.thumbnailArtifactsValidated)
    }

    @Test
    fun ordinaryGalleryJpegIsNeverEligibleForCarving() {
        val container = junk(300) + png() + junk(10)
        val file = tempContainer("IMG_0001.jpg", container)
        val harness = Harness()

        harness.process(
            harness.processor(FakeSegmentFactory(emptyMap())),
            item(file, listOf("dcim", "camera")),
        )

        assertTrue(harness.published.isEmpty())
        assertEquals(0, harness.counters.containersDiscovered)
        assertEquals(0L, harness.counters.bytesScanned)
    }

    @Test
    fun packageFileIsExcludedByExtensionEvenWhenHidden() {
        val file = tempContainer("payload.apk", junk(2000))
        val harness = Harness()

        harness.process(
            harness.processor(FakeSegmentFactory(emptyMap())),
            item(file, listOf("dcim", ".hidden")),
        )

        assertTrue(harness.published.isEmpty())
        assertEquals(0, harness.counters.containersDiscovered)
    }

    @Test
    fun activeContainerPathIsExcludedBeforeAnyScan() {
        val pngBytes = png()
        val file = tempContainer("gallery3d.db", junk(10) + pngBytes + junk(300))
        val canonical = LegacyTreeWalker.canonicalOf(file)
        val harness = Harness()
        val processor = harness.processor(
            FakeSegmentFactory(
                mapOf((10L to pngBytes.size.toLong()) to validSegment(
                    ImageFormat.PNG, 4, 3, pngBytes.size.toLong(), "c".repeat(64),
                )),
            ),
            index = ActiveMediaIndex(paths = setOf(canonical)),
        )

        harness.process(processor, item(file, listOf("dcim", ".hidden")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.activeMediaExcluded)
        assertEquals(1, harness.counters.containersDiscovered)
        assertEquals(0, harness.counters.containersInspected)
        assertEquals(0L, harness.counters.bytesScanned)
    }

    @Test
    fun activeHashMatchExcludesSegmentAndSkipsItsExifThumbnail() {
        val host = hostJpeg()
        val container = junk(50) + host.bytes + junk(200)
        val file = tempContainer("blob.bin", container)
        val hostOffset = 50L
        val activeSha = "d".repeat(64)
        val factory = FakeSegmentFactory(
            mapOf(
                (hostOffset to host.bytes.size.toLong()) to validSegment(
                    ImageFormat.JPEG, 160, 120, host.bytes.size.toLong(), activeSha,
                ),
                ((hostOffset + host.thumbAbsoluteOffset) to host.thumbLength.toLong()) to
                    validSegment(
                        ImageFormat.JPEG, 16, 12, host.thumbLength.toLong(), "e".repeat(64),
                    ),
            ),
        )
        val uriValidator = FakeUriValidator(
            mapOf(
                "content://media/images/7" to validSegment(
                    ImageFormat.JPEG, 160, 120, host.bytes.size.toLong(), activeSha,
                ),
            ),
        )
        val index = ActiveMediaIndex(
            bySize = mapOf(
                host.bytes.size.toLong() to listOf(
                    ActiveEntry(contentUri = "content://media/images/7"),
                ),
            ),
            coveredVolumeIds = setOf("primary"),
        )
        val harness = Harness()
        val processor = harness.processor(factory, uriValidator, index)

        harness.process(processor, item(file, listOf("android", "media", ".cache")))

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.activeMediaExcluded)
        assertEquals(1, harness.counters.embeddedImagesValidated)
        assertEquals(0, harness.counters.embeddedThumbnailsValidated)
        // The thumbnail range was never even validated.
        assertTrue(
            factory.calls.none { it.first == hostOffset + host.thumbAbsoluteOffset },
        )
    }

    @Test
    fun wholeFileJpegPublishesOnlyItsGenuineExifThumbnail() {
        val host = hostJpeg(entropyBytes = 250)
        val file = tempContainer("cachephoto.dat", host.bytes)
        val factory = FakeSegmentFactory(
            mapOf(
                (host.thumbAbsoluteOffset to host.thumbLength.toLong()) to validSegment(
                    ImageFormat.JPEG, 16, 12, host.thumbLength.toLong(), "f".repeat(64),
                ),
            ),
        )
        val harness = Harness()

        harness.process(
            harness.processor(factory),
            item(file, listOf("pictures", ".cache")),
        )

        assertEquals(1, harness.published.size)
        val candidate = harness.published.single()
        assertEquals(host.thumbAbsoluteOffset, candidate.containerOffset)
        assertEquals(host.thumbLength.toLong(), candidate.containerLength)
        assertEquals(16, candidate.widthPx)
        assertEquals(12, candidate.heightPx)
        assertEquals(RecoveryClass.CACHED_OR_THUMBNAIL, candidate.recoveryClass)
        assertEquals(EvidenceTier.E4_THUMBNAIL_QUALITY, candidate.evidenceTier)
        assertEquals(1, harness.counters.embeddedThumbnailsValidated)
        assertEquals(1, harness.counters.thumbnailArtifactsValidated)
        assertEquals(0, harness.counters.embeddedImagesValidated)
        assertEquals(
            ValidationStatus.VALID, candidate.validationStatus,
        )
        assertEquals(
            CandidateAccessibility.ACCESSIBLE, candidate.accessibility,
        )
    }

    @Test
    fun decodeGateFailureAdvancesCursorToNextSegment() {
        val bad = png()
        val good = png()
        val badOffset = 30L
        val goodOffset = badOffset + bad.size + 40
        val container = junk(30) + bad + junk(40) + good + junk(250)
        val file = tempContainer("store.idx", container)
        val factory = FakeSegmentFactory(
            mapOf(
                (badOffset to bad.size.toLong()) to invalid(),
                (goodOffset to good.size.toLong()) to validSegment(
                    ImageFormat.PNG, 4, 3, good.size.toLong(), "0".repeat(64),
                ),
            ),
        )
        val harness = Harness()

        harness.process(
            harness.processor(factory),
            item(file, listOf("dcim", ".hidden")),
        )

        assertEquals(1, harness.published.size)
        assertEquals(goodOffset, harness.published.single().containerOffset)
        assertEquals(2, harness.counters.signatureMatches)
        assertEquals(2, harness.counters.structurallyValidSegments)
        assertEquals(1, harness.counters.invalidSegments)
        assertEquals(1, harness.counters.embeddedImagesValidated)
    }

    @Test
    fun multipleSegmentsPublishAndIdentityClaimsDeduplicateRescan() {
        val first = png()
        val second = png()
        val secondOffset = 20L + first.size + 15
        val container = junk(20) + first + junk(15) + second + junk(250)
        val file = tempContainer("multi.db", container)
        val factory = FakeSegmentFactory(
            mapOf(
                (20L to first.size.toLong()) to validSegment(
                    ImageFormat.PNG, 4, 3, first.size.toLong(), "1".repeat(64),
                ),
                (secondOffset to second.size.toLong()) to validSegment(
                    ImageFormat.PNG, 4, 3, second.size.toLong(), "2".repeat(64),
                ),
            ),
        )
        val harness = Harness()
        val processor = harness.processor(factory)
        val walkItem = item(file, listOf("dcim", ".hidden"))

        harness.process(processor, walkItem)
        assertEquals(2, harness.published.size)
        val ids = harness.published.map { it.candidateId }.toSet()
        assertEquals(2, ids.size)

        // Same session, same item again: identity claims suppress both.
        harness.process(processor, walkItem)
        assertEquals(2, harness.published.size)
        assertEquals(2, harness.counters.identityDuplicatesSuppressed)
    }

    @Test
    fun exhaustedActiveComparisonBudgetIsDisclosedNotAssumed() {
        val pngBytes = png()
        val container = junk(12) + pngBytes + junk(300)
        val file = tempContainer("budget.db", container)
        val size = pngBytes.size.toLong()
        val factory = FakeSegmentFactory(
            mapOf((12L to size) to validSegment(
                ImageFormat.PNG, 4, 3, size, "3".repeat(64),
            )),
        )
        val index = ActiveMediaIndex(
            bySize = mapOf(size to listOf(ActiveEntry(contentUri = "content://x"))),
            coveredVolumeIds = setOf("primary"),
        )
        val harness = Harness()
        val processor = harness.processor(
            factory,
            index = index,
            budgets = WalkBudgets(maxActiveHashChecks = 0),
        )

        harness.process(processor, item(file, listOf("dcim", ".hidden")))

        // Unknown relationship is preserved and disclosed; the segment
        // still publishes on its meaningful hidden provenance.
        assertEquals(1, harness.published.size)
        assertEquals(1, harness.counters.activeComparisonBudgetExhausted)
        assertEquals(0, harness.counters.activeHashChecks)
    }

    @Test
    fun falseSignatureIsCountedInvalidAndNothingPublishes() {
        val container = junk(40) +
            byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
            "this is not really a jpeg stream at all".toByteArray() +
            junk(300)
        val file = tempContainer("noise.bin", container)
        val harness = Harness()

        harness.process(
            harness.processor(FakeSegmentFactory(emptyMap())),
            item(file, listOf("dcim", ".hidden")),
        )

        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.signatureMatches)
        assertEquals(1, harness.counters.invalidSegments)
        assertEquals(0, harness.counters.structurallyValidSegments)
    }
}
