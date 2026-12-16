package app.photorecovery.photo_recovery.engine.restore

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.coordinator.PublicationContext
import app.photorecovery.photo_recovery.engine.coordinator.PublicationGate
import app.photorecovery.photo_recovery.engine.coordinator.PublicationVerdict
import app.photorecovery.photo_recovery.engine.model.EvidenceTier
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.HashVerificationState
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.LocatorKind
import app.photorecovery.photo_recovery.engine.model.QualityClass
import app.photorecovery.photo_recovery.engine.model.RecoveryCandidate
import app.photorecovery.photo_recovery.engine.model.RecoveryClass
import app.photorecovery.photo_recovery.engine.model.RestorationEligibility
import app.photorecovery.photo_recovery.engine.model.SourceDomain
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 8 handler-registry + gate-eligibility regression tests
 * (prepared, not executed under workflow v1.4).
 *
 * Core invariants: eligibility follows genuine handlers only; copy
 * eligibility NEVER upgrades evidence class/tier (§24); Files-trash
 * discovery never implies un-trash support; RAR/7Z/OTHER stay
 * honestly unsupported.
 */
class RestorationHandlerRegistryTest {

    private fun candidate(
        block: RecoveryCandidate.() -> RecoveryCandidate = { this },
    ): RecoveryCandidate = TestFixtures.candidate(
        validationStatus = ValidationStatus.VALID,
        fileFormat = FileFormat.JPEG,
        mimeType = "image/jpeg",
        locatorKind = LocatorKind.FILE_PATH,
        locatorUri = "/dcim/photo.jpg",
        evidenceTier = EvidenceTier.E3_SURVIVING_COPY,
    ).block()

    @Test
    fun handlerMatrixRoutesByExactEvidence() {
        // A. Verified MediaStore trash (API 30+ only).
        val trash = candidate {
            copy(
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                locatorKind = LocatorKind.MEDIA_STORE_URI,
                locatorUri = "content://media/external/images/media/1",
            )
        }
        assertEquals(
            RestorationHandlerKind.MEDIASTORE_TRASH,
            RestorationHandlerRegistry.handlerFor(trash, sdkInt = 33),
        )
        assertNull(RestorationHandlerRegistry.handlerFor(trash, sdkInt = 29))

        // B. Surviving file copy + C. SAF copy.
        assertEquals(
            RestorationHandlerKind.SURVIVING_COPY,
            RestorationHandlerRegistry.handlerFor(candidate(), sdkInt = 33),
        )
        assertEquals(
            RestorationHandlerKind.SAF_COPY,
            RestorationHandlerRegistry.handlerFor(
                candidate { copy(locatorKind = LocatorKind.SAF_URI) },
                sdkInt = 33,
            ),
        )

        // E4 thumbnail/cache copies keep their honest kinds.
        assertEquals(
            RestorationHandlerKind.THUMBNAIL_COPY,
            RestorationHandlerRegistry.handlerFor(
                candidate {
                    copy(
                        evidenceTier = EvidenceTier.E4_THUMBNAIL_QUALITY,
                        qualityClass = QualityClass.THUMBNAIL_SIZE,
                    )
                },
                sdkInt = 33,
            ),
        )

        // D. Embedded range requires host + offset + length.
        val embedded = candidate {
            copy(
                locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
                locatorUri = null,
                hostLocatorUri = "host://1",
                containerOffset = 64L,
                containerLength = 1200L,
            )
        }
        assertEquals(
            RestorationHandlerKind.EMBEDDED_EXTRACTION,
            RestorationHandlerRegistry.handlerFor(embedded, sdkInt = 33),
        )
        assertNull(
            RestorationHandlerRegistry.handlerFor(
                candidate {
                    copy(
                        locatorKind = LocatorKind.EXIF_THUMBNAIL_OF_HOST,
                        locatorUri = null,
                        hostLocatorUri = "/host.jpg",
                    )
                },
                sdkInt = 33,
            ),
        )

        // E. Files-trash documents: copy-recovery kind, NEVER un-trash.
        val filesTrash = candidate {
            copy(
                sourceId = RestorationHandlerRegistry.FILES_TRASH_SOURCE_ID,
                evidenceTier = EvidenceTier.E1_MEDIA_STORE_TRASHED,
                recoveryClass = RecoveryClass.VERIFIED_DELETED,
                locatorKind = LocatorKind.MEDIA_STORE_URI,
                locatorUri = "content://media/external/file/9",
                category = FileCategory.DOCUMENT,
                fileFormat = FileFormat.PDF,
                mimeType = "application/pdf",
            )
        }
        assertEquals(
            RestorationHandlerKind.DOCUMENT_TRASH_COPY,
            RestorationHandlerRegistry.handlerFor(filesTrash, sdkInt = 33),
        )
    }

    @Test
    fun unsupportedShapesHaveNoHandler() {
        // RAR/7Z: validated containers exist but no genuine support claim.
        assertNull(
            RestorationHandlerRegistry.handlerFor(
                candidate {
                    copy(
                        category = FileCategory.ARCHIVE,
                        fileFormat = FileFormat.RAR,
                        mimeType = "application/vnd.rar",
                    )
                },
                sdkInt = 33,
            ),
        )
        assertNull(
            RestorationHandlerRegistry.handlerFor(
                candidate {
                    copy(
                        category = FileCategory.ARCHIVE,
                        fileFormat = FileFormat.SEVEN_ZIP,
                        mimeType = "application/x-7z-compressed",
                    )
                },
                sdkInt = 33,
            ),
        )
        // Category alone never suffices: OTHER stays ineligible.
        assertNull(
            RestorationHandlerRegistry.handlerFor(
                candidate {
                    copy(
                        category = FileCategory.OTHER,
                        fileFormat = FileFormat.UNKNOWN,
                        format = ImageFormat.UNKNOWN,
                        mimeType = null,
                    )
                },
                sdkInt = 33,
            ),
        )
        // OTHER format identity has no registered handler.
        assertNull(
            RestorationHandlerRegistry.handlerFor(
                candidate {
                    copy(
                        category = FileCategory.OTHER,
                        fileFormat = FileFormat.OTHER,
                        format = ImageFormat.UNKNOWN,
                        mimeType = null,
                    )
                },
                sdkInt = 33,
            ),
        )
    }

    private fun context(copyAvailable: Boolean) = PublicationContext(
        sessionId = "session-1",
        emittingSourceId = "src-a",
        registeredSourceIds = setOf("src-a"),
        permittedCategories = setOf(FileCategory.PHOTO, FileCategory.OTHER),
        copyRestorationAvailable = copyAvailable,
    )

    private fun acceptedEligibility(
        candidate: RecoveryCandidate,
        copyAvailable: Boolean,
    ): RestorationEligibility {
        val verdict = PublicationGate.evaluate(candidate, context(copyAvailable))
        assertTrue("expected Accepted, was $verdict", verdict is PublicationVerdict.Accepted)
        return (verdict as PublicationVerdict.Accepted).candidate.restorationEligibility
    }

    @Test
    fun gateOffersCopyEligibilityOnlyThroughGenuineHandlers() {
        val surviving = candidate()
        // Phase 8 wired: handler-backed copy eligibility, class intact.
        assertEquals(
            RestorationEligibility.ELIGIBLE,
            acceptedEligibility(surviving, copyAvailable = true),
        )
        val verdict = PublicationGate.evaluate(surviving, context(copyAvailable = true))
        val accepted = (verdict as PublicationVerdict.Accepted).candidate
        assertEquals(
            "copy eligibility must never promote to VERIFIED_DELETED",
            RecoveryClass.POSSIBLE_SURVIVING_COPY,
            accepted.recoveryClass,
        )
        assertEquals(EvidenceTier.E3_SURVIVING_COPY, accepted.evidenceTier)
        // Legacy harnesses (handlers not wired): stays INELIGIBLE.
        assertEquals(
            RestorationEligibility.INELIGIBLE,
            acceptedEligibility(surviving, copyAvailable = false),
        )
    }

    @Test
    fun gateKeepsEncryptedAndHandlerlessCandidatesIneligible() {
        // VALID + encrypted is a contradiction (§7): rejected outright,
        // never published as restorable.
        val encrypted = candidate().copy(encrypted = true)
        val encryptedVerdict =
            PublicationGate.evaluate(encrypted, context(copyAvailable = true))
        assertTrue(
            "VALID+encrypted must be rejected, was $encryptedVerdict",
            encryptedVerdict is PublicationVerdict.Rejected,
        )
        val handlerless = candidate {
            copy(
                category = FileCategory.OTHER,
                fileFormat = FileFormat.OTHER,
                format = ImageFormat.UNKNOWN,
                mimeType = null,
            )
        }
        assertEquals(
            RestorationEligibility.INELIGIBLE,
            acceptedEligibility(handlerless, copyAvailable = true),
        )
    }

    @Test
    fun gateKeepsEmbeddedClassWhileAllowingExtractionEligibility() {
        val embedded = TestFixtures.candidate(
            validationStatus = ValidationStatus.VALID,
            domain = SourceDomain.UNKNOWN_SOURCE,
            locatorKind = LocatorKind.EMBEDDED_IN_CONTAINER,
            locatorUri = null,
            hostLocatorUri = "/host.jpg",
            containerOffset = 64L,
            containerLength = 1200L,
            evidenceTier = EvidenceTier.E4_THUMBNAIL_QUALITY,
            qualityClass = QualityClass.THUMBNAIL_SIZE,
            recoveryClass = RecoveryClass.CACHED_OR_THUMBNAIL,
            category = FileCategory.PHOTO,
            fileFormat = FileFormat.JPEG,
            mimeType = "image/jpeg",
            hashVerificationState = HashVerificationState.VERIFIED,
        )
        val verdict = PublicationGate.evaluate(embedded, context(copyAvailable = true))
        assertTrue(verdict is PublicationVerdict.Accepted)
        val accepted = (verdict as PublicationVerdict.Accepted).candidate
        assertEquals(RestorationEligibility.ELIGIBLE, accepted.restorationEligibility)
        assertEquals(RecoveryClass.CACHED_OR_THUMBNAIL, accepted.recoveryClass)
    }
}
