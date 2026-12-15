package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.ExistingMediaRelationship
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import app.photorecovery.photo_recovery.engine.validation.CandidateContentValidator
import app.photorecovery.photo_recovery.engine.validation.ContentValidation
import app.photorecovery.photo_recovery.engine.validation.ContentValidationResult
import app.photorecovery.photo_recovery.engine.validation.ContentValidator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Phase 5 walk-generalisation tests (prepared; owner's pass executes):
 * category routing by bytes, video/audio publication through the shared
 * walk substrate, messaging ordinary-file rejection, backup-location
 * publication, per-category active indexes, and removable-volume
 * accounting. Every scenario asserts candidate shape AND counters.
 */
class WalkPhase5Test {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun jpegBytes(width: Int = 4000, height: Int = 3000): ByteArray = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(),
        0xFF.toByte(), 0xC0.toByte(), 0x00, 0x11, 0x08,
        (height shr 8).toByte(), height.toByte(),
        (width shr 8).toByte(), width.toByte(),
        0x03, 0x01, 0x22, 0x00, 0x02, 0x11, 0x01, 0x03, 0x11, 0x01,
    )

    private fun bmffBytes(brand: String): ByteArray {
        val bytes = ByteArray(32)
        bytes[4] = 'f'.code.toByte()
        bytes[5] = 't'.code.toByte()
        bytes[6] = 'y'.code.toByte()
        bytes[7] = 'p'.code.toByte()
        brand.forEachIndexed { i, c -> bytes[8 + i] = c.code.toByte() }
        return bytes
    }

    private fun mp3Bytes(): ByteArray =
        byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte()) +
            ByteArray(29)

    private class FakePhotoValidator(
        private val results: Map<String, ContentValidation>,
    ) : CandidateContentValidator {
        override fun validate(locatorUri: String): ContentValidation =
            results[locatorUri]
                ?: ContentValidation(ValidationStatus.INVALID_STRUCTURE, FailureReason.IO_ERROR)
    }

    private class FakeCategoryValidator(
        override val category: FileCategory,
        private val results: Map<String, ContentValidationResult>,
    ) : ContentValidator {
        override val supportedFormats: Set<FileFormat> = emptySet()
        override fun validate(locatorUri: String): ContentValidationResult =
            results[locatorUri] ?: ContentValidationResult(
                status = ValidationStatus.INVALID_STRUCTURE,
                failureReason = FailureReason.IO_ERROR,
            )
    }

    private fun validPhoto(size: Long, width: Int = 4000, height: Int = 3000) =
        ContentValidation(
            status = ValidationStatus.VALID,
            failureReason = FailureReason.NONE,
            format = ImageFormat.JPEG,
            widthPx = width,
            heightPx = height,
            sizeBytes = size,
            sha256 = "a".repeat(64),
        )

    private fun tempFile(name: String, bytes: ByteArray): File {
        val dir = tmp.newFolder()
        return File(dir, name).apply { writeBytes(bytes) }
    }

    private fun item(
        file: File,
        segments: List<String>,
        isRemovableVolume: Boolean = false,
    ) = WalkItem(
        identityKeys = setOf(WalkIdentityRegistry.pathKey(LegacyTreeWalker.canonicalOf(file))),
        locatorKind = LocatorKind.FILE_PATH,
        locatorUri = file.absolutePath,
        volumeId = if (isRemovableVolume) "sd1" else "primary",
        isRemovableVolume = isRemovableVolume,
        displayName = file.name,
        declaredSizeBytes = file.length(),
        lastModifiedMs = 1_700_000_000_000L,
        pathSegmentsLower = segments,
        inNomediaDir = false,
        hasUsableExtension = true,
        canonicalPathForIndex = LegacyTreeWalker.canonicalOf(file),
        opener = { file.inputStream() },
    )

    private inner class Harness {
        val counters = WalkCounters("test-source")
        val registry = WalkIdentityRegistry().apply { beginSession("session-1") }
        val published = mutableListOf<RecoveryCandidate>()

        fun processor(
            photo: CandidateContentValidator? = null,
            video: ContentValidator? = null,
            audio: ContentValidator? = null,
            // §3: backup-provenance publication requires proven-complete
            // index coverage; the harness default models a complete index.
            index: ActiveMediaIndex = ActiveMediaIndex(
                complete = true,
                coveredVolumeIds = setOf("primary", "sd1"),
            ),
        ) = WalkFileProcessor(
            sourceKind = WalkSourceKind.HIDDEN_SURVIVORS,
            sourceId = "test-source",
            sessionId = "session-1",
            budgets = WalkBudgets(),
            counters = counters,
            activeIndex = SharedActiveMediaIndex { index },
            identityRegistry = registry,
            fileValidator = photo ?: FakePhotoValidator(emptyMap()),
            uriValidator = photo ?: FakePhotoValidator(emptyMap()),
            videoValidator = video,
            audioValidator = audio,
            clock = { 1000L },
        )

        fun process(processor: WalkFileProcessor, item: WalkItem) = runBlocking {
            processor.process(item) { published.add(it) }
        }
    }

    // --- Category routing by bytes (never by file name) -------------------

    @Test
    fun mediaSnifferRoutesByMagicNotName() {
        assertEquals(FileCategory.VIDEO, WalkMediaSniffer.categoryOf(bmffBytes("isom")))
        assertEquals(FileCategory.AUDIO, WalkMediaSniffer.categoryOf(bmffBytes("M4A ")))
        assertEquals(FileCategory.AUDIO, WalkMediaSniffer.categoryOf(mp3Bytes()))
        assertEquals(
            FileCategory.VIDEO,
            WalkMediaSniffer.categoryOf(
                byteArrayOf(0x1A, 0x45, 0xDF.toByte(), 0xA3.toByte()) + ByteArray(28),
            ),
        )
        assertEquals(
            FileCategory.AUDIO,
            WalkMediaSniffer.categoryOf(
                byteArrayOf('R'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte(), 'F'.code.toByte()) +
                    ByteArray(4) +
                    byteArrayOf('W'.code.toByte(), 'A'.code.toByte(), 'V'.code.toByte(), 'E'.code.toByte()),
            ),
        )
        assertNull(WalkMediaSniffer.categoryOf(byteArrayOf(1, 2, 3)))
        assertNull(WalkMediaSniffer.categoryOf(ByteArray(32)))
    }

    // --- Video/audio through the shared walk substrate --------------------

    @Test
    fun hiddenVideoPublishesAsVideoSurvivingCopyWithMeasuredFacts() {
        val file = tempFile("clip.mp4", bmffBytes("isom"))
        val video = FakeCategoryValidator(
            FileCategory.VIDEO,
            mapOf(
                file.absolutePath to ContentValidationResult(
                    status = ValidationStatus.VALID,
                    fileFormat = FileFormat.MP4,
                    mimeType = "video/mp4",
                    widthPx = 1920,
                    heightPx = 1080,
                    sizeBytes = file.length(),
                    durationMs = 12_000L,
                    sha256 = "b".repeat(64),
                    hashVerificationState = HashVerificationState.VERIFIED,
                    sampledFrameDecoded = true,
                ),
            ),
        )
        val harness = Harness()
        harness.process(
            harness.processor(video = video),
            item(file, listOf("movies", ".hidden")),
        )

        val candidate = harness.published.single()
        assertEquals(FileCategory.VIDEO, candidate.category)
        assertEquals(FileFormat.MP4, candidate.fileFormat)
        assertEquals(1920, candidate.widthPx)
        assertEquals(1080, candidate.heightPx)
        assertEquals(12_000L, candidate.durationMs)
        assertEquals(QualityClass.UNKNOWN, candidate.qualityClass)
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, candidate.evidenceTier)
        assertTrue(candidate.previewAvailable)
        assertEquals(HashVerificationState.VERIFIED, candidate.hashVerificationState)
        assertEquals(1, harness.counters.published)
        assertEquals(1, harness.counters.survivingCopiesValidated)
    }

    @Test
    fun deferredHashAudioPublishesWithUnknownRelationshipNeverVerified() {
        val file = tempFile("voice_note.mp3", mp3Bytes())
        val audio = FakeCategoryValidator(
            FileCategory.AUDIO,
            mapOf(
                file.absolutePath to ContentValidationResult(
                    status = ValidationStatus.VALID,
                    fileFormat = FileFormat.MP3,
                    mimeType = "audio/mpeg",
                    sizeBytes = file.length(),
                    durationMs = 30_000L,
                    sha256 = null,
                    hashVerificationState = HashVerificationState.DEFERRED,
                ),
            ),
        )
        val harness = Harness()
        harness.process(
            harness.processor(audio = audio),
            item(file, listOf("music", "temp")),
        )

        val candidate = harness.published.single()
        assertEquals(FileCategory.AUDIO, candidate.category)
        assertEquals(FileFormat.MP3, candidate.fileFormat)
        assertEquals(30_000L, candidate.durationMs)
        assertNull(candidate.widthPx)
        assertEquals(HashVerificationState.DEFERRED, candidate.hashVerificationState)
        assertEquals(ExistingMediaRelationship.UNKNOWN, candidate.existingMediaRelationship)
        assertNull(candidate.sha256)
        assertNull(candidate.exactDuplicateGroupId)
    }

    @Test
    fun audioIsNeverFilteredByPhotoRelevanceRules() {
        // "icon" in the name would filter a tiny photo; audio lanes have
        // no relevance rule at all.
        val file = tempFile("icon_theme.mp3", mp3Bytes())
        val audio = FakeCategoryValidator(
            FileCategory.AUDIO,
            mapOf(
                file.absolutePath to ContentValidationResult(
                    status = ValidationStatus.VALID,
                    fileFormat = FileFormat.MP3,
                    mimeType = "audio/mpeg",
                    sizeBytes = file.length(),
                    durationMs = 5_000L,
                    sha256 = "c".repeat(64),
                    hashVerificationState = HashVerificationState.VERIFIED,
                ),
            ),
        )
        val harness = Harness()
        harness.process(
            harness.processor(audio = audio),
            item(file, listOf("music", "temp")),
        )
        assertEquals(1, harness.published.size)
        assertEquals(0, harness.counters.filteredIrrelevant)
    }

    @Test
    fun categoryIsolationVideoBytesNeverPublishThroughAudioLane() {
        val file = tempFile("clip.mp4", bmffBytes("isom"))
        val audio = FakeCategoryValidator(
            FileCategory.AUDIO,
            mapOf(
                file.absolutePath to ContentValidationResult(
                    status = ValidationStatus.VALID,
                    fileFormat = FileFormat.MP3,
                    sizeBytes = file.length(),
                    sha256 = "d".repeat(64),
                    hashVerificationState = HashVerificationState.VERIFIED,
                ),
            ),
        )
        val harness = Harness()
        // No video validator wired: the video lane is honestly unsupported.
        harness.process(
            harness.processor(audio = audio),
            item(file, listOf("movies", ".hidden")),
        )
        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.invalidOrInaccessible)
    }

    // --- Messaging-shared provenance ---------------------------------------

    @Test
    fun ordinaryMessagingFileIsRejectedNotRecovered() {
        val file = tempFile("IMG-20240101-WA0001.jpg", jpegBytes())
        val harness = Harness()
        harness.process(
            harness.processor(photo = FakePhotoValidator(mapOf(file.absolutePath to validPhoto(file.length())))),
            item(file, listOf("android", "media", "com.whatsapp", "whatsapp", "media", "whatsapp images")),
        )
        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.rejectedOrdinary)
        assertEquals(0, harness.counters.messagingArtifactsValidated)
    }

    @Test
    fun hiddenMessagingArtifactPublishesWithMessagingProvenance() {
        val file = tempFile("status1.jpg", jpegBytes(400, 300))
        val harness = Harness()
        harness.process(
            harness.processor(
                photo = FakePhotoValidator(
                    mapOf(file.absolutePath to validPhoto(file.length(), 400, 300)),
                ),
            ),
            item(file, listOf("android", "media", "com.whatsapp", "whatsapp", "media", ".statuses")),
        )
        val candidate = harness.published.single()
        assertEquals(SourceDomain.MESSAGING_SHARED, candidate.domain)
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, candidate.evidenceTier)
        assertEquals(1, harness.counters.messagingArtifactsValidated)
    }

    // --- Backup-location provenance ----------------------------------------

    @Test
    fun backupFolderFilePublishesAsPossibleBackupCopyNeverDeleted() {
        val file = tempFile("IMG_2023.jpg", jpegBytes())
        // Phase 8 (§23): positive backup-artifact provenance — a
        // recognized backup index sibling in the same directory.
        File(file.parentFile, "backup_index.json").writeText(
            "IMG_2023.jpg\t" + file.length() + "\n" +
                "IMG_2022.jpg\t123\nnotes.txt\t10\n",
        )
        val harness = Harness()
        harness.process(
            harness.processor(photo = FakePhotoValidator(mapOf(file.absolutePath to validPhoto(file.length())))),
            item(file, listOf("backup")),
        )
        val candidate = harness.published.single()
        assertEquals(SourceDomain.BACKUP_SHARED, candidate.domain)
        // E3 possible surviving copy — deletion is never claimed.
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, candidate.evidenceTier)
        assertEquals(RecoveryClass.POSSIBLE_SURVIVING_COPY, candidate.recoveryClass)
        assertEquals(1, harness.counters.backupArtifactsValidated)
        assertEquals(0, harness.counters.rejectedOrdinary)
    }

    @Test
    fun removableVolumeInspectionIsCounted() {
        val file = tempFile("IMG_SD.jpg", jpegBytes())
        // Phase 8 (§23): backup index sibling proves artifact provenance.
        File(file.parentFile, "backup_index.json").writeText(
            "IMG_2023.jpg\t" + file.length() + "\n" +
                "IMG_2022.jpg\t123\nnotes.txt\t10\n",
        )
        val harness = Harness()
        harness.process(
            harness.processor(photo = FakePhotoValidator(mapOf(file.absolutePath to validPhoto(file.length())))),
            item(file, listOf("backup"), isRemovableVolume = true),
        )
        assertEquals(1, harness.published.size)
        assertEquals("sd1", harness.published.single().volumeId)
        assertEquals(1, harness.counters.removableVolumeFilesInspected)
        assertEquals(1, harness.counters.backupArtifactsValidated)
    }

    // --- Pure classifier / gate rules --------------------------------------

    @Test
    fun domainClassifierBackupAndMessagingTokens() {
        assertEquals(
            SourceDomain.BACKUP_SHARED,
            WalkDomainClassifier.classifySegments(listOf("storage", "backups"), false),
        )
        // §17: the token must be a COMPLETE segment — a compound
        // segment merely containing the words establishes nothing.
        assertEquals(
            SourceDomain.UNKNOWN_SOURCE,
            WalkDomainClassifier.classifySegments(listOf("phone migration"), false),
        )
        assertEquals(
            SourceDomain.BACKUP_SHARED,
            WalkDomainClassifier.classifySegments(listOf("migration"), false),
        )
        assertEquals(
            SourceDomain.BACKUP_SHARED,
            WalkDomainClassifier.classifySegments(listOf("backup2024"), false),
        )
        assertEquals(
            SourceDomain.MESSAGING_SHARED,
            WalkDomainClassifier.classifySegments(listOf("android", "media", "org.telegram.messenger"), false),
        )
        // Cache/thumbnail truth still outranks backup provenance.
        assertEquals(
            SourceDomain.CACHE_THUMBNAILS,
            WalkDomainClassifier.classifySegments(listOf("backup", ".thumbnails"), false),
        )
        // §17: substring/hyphenated lookalikes establish nothing;
        // only a complete backup segment qualifies. (Phase 6 accepted
        // hyphenated tokens; Phase 7 deliberately tightens this.)
        assertEquals(
            SourceDomain.UNKNOWN_SOURCE,
            WalkDomainClassifier.classifySegments(listOf("notbackup"), false),
        )
        assertEquals(
            SourceDomain.UNKNOWN_SOURCE,
            WalkDomainClassifier.classifySegments(listOf("my-backup-photos"), false),
        )
        assertEquals(
            SourceDomain.UNKNOWN_SOURCE,
            WalkDomainClassifier.classifySegments(listOf("backup-old"), false),
        )
        assertEquals(
            SourceDomain.UNKNOWN_SOURCE,
            WalkDomainClassifier.classifySegments(listOf("deleted"), false),
        )
    }

    @Test
    fun misleadingBackupFolderNamesRejectedEvenWithCompleteIndex() {
        // §17: ordinary files deliberately placed in misleadingly named
        // folders (complete index, verified hash) still never publish
        // without genuine backup provenance.
        for (segments in listOf(
            listOf("notbackup"),
            listOf("my-backup-photos"),
            listOf("backup-old"),
            listOf("deleted"),
            listOf("trash"),
        )) {
            val file = tempFile("IMG_2023.jpg", jpegBytes())
            val harness = Harness()
            harness.process(
                harness.processor(
                    photo = FakePhotoValidator(mapOf(file.absolutePath to validPhoto(file.length()))),
                ),
                item(file, segments),
            )
            assertTrue(
                "segments=$segments must not publish",
                harness.published.isEmpty(),
            )
            assertEquals(1, harness.counters.rejectedOrdinary)
        }
    }

    @Test
    fun backupFolderFileRejectedWhenActiveIndexIncomplete() {
        // §3: folder name alone + incomplete index = ordinary file.
        val file = tempFile("IMG_2023.jpg", jpegBytes())
        val harness = Harness()
        harness.process(
            harness.processor(
                photo = FakePhotoValidator(mapOf(file.absolutePath to validPhoto(file.length()))),
                index = ActiveMediaIndex(),
            ),
            item(file, listOf("backup")),
        )
        assertTrue(harness.published.isEmpty())
        assertEquals(1, harness.counters.rejectedOrdinary)
    }

    @Test
    fun publicationGateBackupStandardPublishesMessagingStandardRejects() {
        fun decide(
            domain: SourceDomain,
            activeIndexComplete: Boolean = true,
            hashVerifiedNotActive: Boolean = true,
            backupStructureProven: Boolean = true,
        ) = WalkPublicationLogic.decide(
            sourceKind = WalkSourceKind.HIDDEN_SURVIVORS,
            locationKind = WalkLocationKind.STANDARD,
            hasUsableExtension = true,
            isActivePath = false,
            hashMatchesActive = false,
            thumbnailTiedToActive = false,
            irrelevant = false,
            domain = domain,
            activeIndexComplete = activeIndexComplete,
            hashVerifiedNotActive = hashVerifiedNotActive,
            backupStructureProven = backupStructureProven,
        )
        val backupDecision = decide(SourceDomain.BACKUP_SHARED)
        assertTrue(backupDecision is WalkPublication.Publish)
        assertEquals(
            EvidenceTier.E3_SURVIVING_COPY,
            (backupDecision as WalkPublication.Publish).evidenceTier,
        )
        // §3: without proven-complete index coverage the same backup
        // location is an ordinary file — rejected, never inflated.
        assertEquals(
            WalkPublication.RejectOrdinary,
            decide(SourceDomain.BACKUP_SHARED, activeIndexComplete = false),
        )
        // §17: without byte-proven non-activity (verified hash) the
        // backup exception fails closed even with complete coverage.
        assertEquals(
            WalkPublication.RejectOrdinary,
            decide(SourceDomain.BACKUP_SHARED, hashVerifiedNotActive = false),
        )
        // Phase 8 (§23): complete index + verified hash WITHOUT positive
        // backup-artifact provenance still fails closed.
        assertEquals(
            WalkPublication.RejectOrdinary,
            decide(SourceDomain.BACKUP_SHARED, backupStructureProven = false),
        )
        assertEquals(WalkPublication.RejectOrdinary, decide(SourceDomain.MESSAGING_SHARED))
        assertEquals(WalkPublication.RejectOrdinary, decide(SourceDomain.GALLERY_CAMERA))
    }

    @Test
    fun audioOnlyMp4SniffedAsVideoFallsBackToAudioLane() {
        // §13: BMFF category is decided by parsed tracks, not the
        // sniffed brand lane. The video lane rejects (no vide track);
        // the sibling audio lane validates — category follows the
        // validating lane, counted once.
        val file = tempFile("clip.mp4", bmffBytes("isom"))
        val video = FakeCategoryValidator(
            FileCategory.VIDEO,
            mapOf(
                file.absolutePath to ContentValidationResult(
                    status = ValidationStatus.INVALID_STRUCTURE,
                    fileFormat = FileFormat.MP4,
                    sizeBytes = file.length(),
                ),
            ),
        )
        val audio = FakeCategoryValidator(
            FileCategory.AUDIO,
            mapOf(
                file.absolutePath to ContentValidationResult(
                    status = ValidationStatus.VALID,
                    fileFormat = FileFormat.M4A,
                    mimeType = "audio/mp4",
                    sizeBytes = file.length(),
                    durationMs = 8_000L,
                    sha256 = "c".repeat(64),
                    hashVerificationState = HashVerificationState.VERIFIED,
                ),
            ),
        )
        val harness = Harness()
        harness.process(
            harness.processor(video = video, audio = audio),
            item(file, listOf("movies", ".hidden")),
        )
        val candidate = harness.published.single()
        assertEquals(FileCategory.AUDIO, candidate.category)
        assertEquals(FileFormat.M4A, candidate.fileFormat)
        assertEquals(1, harness.counters.categoryLaneFallbacks)
        assertEquals(1, harness.counters.published)
    }

    @Test
    fun sharedContainerRejectedByBothLanesFailsClosed() {
        val file = tempFile("clip.mp4", bmffBytes("isom"))
        val video = FakeCategoryValidator(FileCategory.VIDEO, emptyMap())
        val audio = FakeCategoryValidator(FileCategory.AUDIO, emptyMap())
        val harness = Harness()
        harness.process(
            harness.processor(video = video, audio = audio),
            item(file, listOf("movies", ".hidden")),
        )
        assertTrue(harness.published.isEmpty())
        assertEquals(0, harness.counters.categoryLaneFallbacks)
        assertEquals(1, harness.counters.invalidOrInaccessible)
    }

    // --- Per-category active indexes ----------------------------------------

    @Test
    fun sharedIndexBuildsIndependentlyPerCategoryAndInvalidatesTogether() {
        val built = mutableListOf<FileCategory>()
        val shared = SharedActiveMediaIndex { category ->
            built.add(category)
            ActiveMediaIndex()
        }
        shared.get(FileCategory.PHOTO)
        shared.get(FileCategory.PHOTO)
        shared.get(FileCategory.VIDEO)
        shared.get(FileCategory.AUDIO)
        assertEquals(
            listOf(FileCategory.PHOTO, FileCategory.VIDEO, FileCategory.AUDIO),
            built,
        )
        shared.invalidate()
        shared.get(FileCategory.VIDEO)
        assertEquals(4, built.size)
        assertEquals(FileCategory.VIDEO, built.last())
    }
}
