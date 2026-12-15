package app.photorecovery.photo_recovery.engine.validation

import app.photorecovery.photo_recovery.engine.TestFixtures
import app.photorecovery.photo_recovery.engine.model.FailureReason
import app.photorecovery.photo_recovery.engine.model.FileCategory
import app.photorecovery.photo_recovery.engine.model.FileFormat
import app.photorecovery.photo_recovery.engine.model.ImageFormat
import app.photorecovery.photo_recovery.engine.model.ValidationStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ValidatorRegistry] + [ImageContentValidatorAdapter] (Phase 3A):
 * the shipped photo validator is exposed generically; unimplemented
 * categories honestly have no validator (never a fake pass).
 */
class ValidatorRegistryTest {

    private fun fakePhotoValidator(
        format: ImageFormat = ImageFormat.JPEG,
        status: ValidationStatus = ValidationStatus.VALID,
    ) = CandidateContentValidator {
        ContentValidation(
            status = status,
            failureReason = if (status == ValidationStatus.VALID) {
                FailureReason.NONE
            } else {
                FailureReason.INVALID_IMAGE
            },
            format = format,
            widthPx = 4000,
            heightPx = 3000,
            sizeBytes = 2_000_000L,
            sha256 = TestFixtures.VALID_SHA256,
        )
    }

    @Test
    fun adapterExposesPhotoCategoryAndAuditedFormatsOnly() {
        val adapter = ImageContentValidatorAdapter(fakePhotoValidator())
        assertEquals(FileCategory.PHOTO, adapter.category)
        assertEquals(
            setOf(
                FileFormat.JPEG,
                FileFormat.PNG,
                FileFormat.WEBP,
                FileFormat.HEIF,
                FileFormat.AVIF,
                FileFormat.GIF,
            ),
            adapter.supportedFormats,
        )
    }

    @Test
    fun adapterMapsPhotoResultToGenericResult() {
        val adapter = ImageContentValidatorAdapter(fakePhotoValidator())
        val result = adapter.validate("content://media/external/images/media/1")
        assertTrue(result.isValid)
        assertEquals(FileFormat.JPEG, result.fileFormat)
        assertEquals("image/jpeg", result.mimeType)
        assertEquals(4000, result.widthPx)
        assertEquals(3000, result.heightPx)
        assertEquals(2_000_000L, result.sizeBytes)
        assertEquals(TestFixtures.VALID_SHA256, result.sha256)
        assertNull(result.durationMs)
        assertNull(result.pageCount)
    }

    @Test
    fun adapterPreservesInvalidVerdicts() {
        val adapter = ImageContentValidatorAdapter(
            fakePhotoValidator(status = ValidationStatus.INVALID_STRUCTURE),
        )
        val result = adapter.validate("content://media/external/images/media/1")
        assertEquals(ValidationStatus.INVALID_STRUCTURE, result.status)
        assertEquals(FailureReason.INVALID_IMAGE, result.failureReason)
    }

    @Test
    fun registryReturnsNullForUnimplementedCategories() {
        val registry = ValidatorRegistry()
        assertNull(registry.validatorFor(FileCategory.PHOTO))
        registry.register(ImageContentValidatorAdapter(fakePhotoValidator()))
        assertEquals(
            FileCategory.PHOTO,
            registry.validatorFor(FileCategory.PHOTO)?.category,
        )
        // Phase 4A/5A categories: honestly absent in this build.
        assertNull(registry.validatorFor(FileCategory.VIDEO))
        assertNull(registry.validatorFor(FileCategory.AUDIO))
        assertNull(registry.validatorFor(FileCategory.DOCUMENT))
        assertNull(registry.validatorFor(FileCategory.ARCHIVE))
        assertEquals(setOf(FileCategory.PHOTO), registry.supportedCategories())
    }

    @Test
    fun registryLookupByFormatUsesRegisteredSupport() {
        val registry = ValidatorRegistry()
        registry.register(ImageContentValidatorAdapter(fakePhotoValidator()))
        assertEquals(
            FileCategory.PHOTO,
            registry.validatorForFormat(FileFormat.PNG)?.category,
        )
        // MP4 has no validator in Phase 3A — null, never a guessed match.
        assertNull(registry.validatorForFormat(FileFormat.MP4))
        assertNull(registry.validatorForFormat(FileFormat.PDF))
    }

    @Test
    fun duplicateCategoryRegistrationRejected() {
        val registry = ValidatorRegistry()
        registry.register(ImageContentValidatorAdapter(fakePhotoValidator()))
        assertThrows(IllegalArgumentException::class.java) {
            registry.register(ImageContentValidatorAdapter(fakePhotoValidator()))
        }
    }
}
