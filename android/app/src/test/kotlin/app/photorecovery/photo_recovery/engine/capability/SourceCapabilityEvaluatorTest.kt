package app.photorecovery.photo_recovery.engine.capability

import app.photorecovery.photo_recovery.engine.model.AccessPlane
import app.photorecovery.photo_recovery.engine.model.CapabilityStatus
import app.photorecovery.photo_recovery.engine.model.PhotoAccessState
import app.photorecovery.photo_recovery.engine.model.PlaneAvailability
import app.photorecovery.photo_recovery.engine.sources.AccessRequirement
import app.photorecovery.photo_recovery.engine.sources.SourceDescriptor
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure capability-evaluation matrix for [SourceCapabilityEvaluator]:
 * every status (available / limited / denied / unsupported / inaccessible)
 * and every access plane kept distinct.
 */
class SourceCapabilityEvaluatorTest {

    private fun planes(
        mediaStore: Boolean = true,
        legacyFileSystem: Boolean = false,
        saf: Boolean = false,
        allFilesAccess: Boolean = false,
        usbHostMassStorage: Boolean = false,
    ): PlaneAvailability = PlaneAvailability(
        mediaStore = mediaStore,
        legacyFileSystem = legacyFileSystem,
        saf = saf,
        allFilesAccess = allFilesAccess,
        usbHostMassStorage = usbHostMassStorage,
    )

    private fun evaluate(
        plane: AccessPlane,
        requirement: AccessRequirement = AccessRequirement.ANY_PHOTO_ACCESS,
        sdkInt: Int = 34,
        photoAccess: PhotoAccessState = PhotoAccessState.FULL_ACCESS,
        availability: PlaneAvailability = planes(),
        minSdk: Int = 24,
    ): Pair<CapabilityStatus, String?> = SourceCapabilityEvaluator.evaluate(
        descriptor = SourceDescriptor(
            sourceId = "src-test",
            plane = plane,
            minSdk = minSdk,
            accessRequirement = requirement,
        ),
        sdkInt = sdkInt,
        photoAccess = photoAccess,
        planes = availability,
    )

    @Test
    fun belowDescriptorMinSdkIsUnsupported() {
        val (status, reason) = evaluate(
            plane = AccessPlane.MEDIA_STORE,
            sdkInt = 29,
            minSdk = 30,
        )
        assertEquals(CapabilityStatus.UNSUPPORTED, status)
        assertEquals("sdk_below_min", reason)
    }

    @Test
    fun mediaStoreFullAccessAvailable() {
        val (status, reason) = evaluate(AccessPlane.MEDIA_STORE)
        assertEquals(CapabilityStatus.AVAILABLE, status)
        assertEquals(null, reason)
    }

    @Test
    fun mediaStoreDeniedWhenPhotoAccessDenied() {
        val (status, reason) = evaluate(
            AccessPlane.MEDIA_STORE,
            photoAccess = PhotoAccessState.DENIED,
        )
        assertEquals(CapabilityStatus.DENIED, status)
        assertEquals("photo_access_denied", reason)
    }

    @Test
    fun mediaStoreUnsupportedWhenPlaneUnavailable() {
        val (status, reason) = evaluate(
            AccessPlane.MEDIA_STORE,
            availability = planes(mediaStore = false),
        )
        assertEquals(CapabilityStatus.UNSUPPORTED, status)
        assertEquals("media_store_unavailable", reason)
    }

    @Test
    fun selectedAccessLimitsFullRequirementSourcesOnly() {
        // FULL_PHOTO_ACCESS under selected access -> LIMITED (not hidden).
        val (limitedStatus, limitedReason) = evaluate(
            AccessPlane.MEDIA_STORE,
            requirement = AccessRequirement.FULL_PHOTO_ACCESS,
            photoAccess = PhotoAccessState.SELECTED_ACCESS,
        )
        assertEquals(CapabilityStatus.LIMITED, limitedStatus)
        assertEquals("selected_photos_access", limitedReason)

        // LEGACY_OR_FULL under selected access -> LIMITED as well.
        val (legacyLimited, _) = evaluate(
            AccessPlane.MEDIA_STORE,
            requirement = AccessRequirement.LEGACY_OR_FULL_PHOTO_ACCESS,
            photoAccess = PhotoAccessState.SELECTED_ACCESS,
        )
        assertEquals(CapabilityStatus.LIMITED, legacyLimited)

        // ANY_PHOTO_ACCESS tolerates selected access for enumeration.
        val (anyStatus, _) = evaluate(
            AccessPlane.MEDIA_STORE,
            requirement = AccessRequirement.ANY_PHOTO_ACCESS,
            photoAccess = PhotoAccessState.SELECTED_ACCESS,
        )
        assertEquals(CapabilityStatus.AVAILABLE, anyStatus)

        // Legacy-full satisfies a FULL requirement (API ≤ 32 devices).
        val (legacyFull, _) = evaluate(
            AccessPlane.MEDIA_STORE,
            requirement = AccessRequirement.FULL_PHOTO_ACCESS,
            sdkInt = 32,
            photoAccess = PhotoAccessState.LEGACY_FULL_ACCESS,
        )
        assertEquals(CapabilityStatus.AVAILABLE, legacyFull)
    }

    @Test
    fun legacyFileSystemPlaneRules() {
        val (inaccessible, inaccessibleReason) = evaluate(
            AccessPlane.LEGACY_FILE_SYSTEM,
            sdkInt = 36,
            availability = planes(legacyFileSystem = false),
        )
        assertEquals(CapabilityStatus.INACCESSIBLE, inaccessible)
        assertEquals("legacy_filesystem_unavailable", inaccessibleReason)

        val (available, _) = evaluate(
            AccessPlane.LEGACY_FILE_SYSTEM,
            sdkInt = 32,
            photoAccess = PhotoAccessState.LEGACY_FULL_ACCESS,
            availability = planes(legacyFileSystem = true),
        )
        assertEquals(CapabilityStatus.AVAILABLE, available)

        // Modern full access does NOT imply legacy filesystem plane access.
        val (denied, deniedReason) = evaluate(
            AccessPlane.LEGACY_FILE_SYSTEM,
            sdkInt = 34,
            photoAccess = PhotoAccessState.FULL_ACCESS,
            availability = planes(legacyFileSystem = true),
        )
        assertEquals(CapabilityStatus.DENIED, denied)
        assertEquals("legacy_read_not_granted", deniedReason)
    }

    @Test
    fun safPlaneDependsOnlyOnUserGrant() {
        val (granted, _) = evaluate(
            AccessPlane.SAF,
            requirement = AccessRequirement.NONE,
            photoAccess = PhotoAccessState.DENIED,
            availability = planes(saf = true),
        )
        assertEquals(CapabilityStatus.AVAILABLE, granted)

        val (missing, reason) = evaluate(
            AccessPlane.SAF,
            requirement = AccessRequirement.NONE,
            availability = planes(saf = false),
        )
        assertEquals(CapabilityStatus.DENIED, missing)
        assertEquals("no_saf_grant", reason)
    }

    @Test
    fun allFilesAndUsbPlanesAreNeverImplicitlyAvailable() {
        val (allFilesDenied, allFilesReason) = evaluate(
            AccessPlane.ALL_FILES_ACCESS,
            availability = planes(allFilesAccess = false),
        )
        assertEquals(CapabilityStatus.DENIED, allFilesDenied)
        assertEquals("all_files_not_granted", allFilesReason)

        val (usbUnsupported, usbReason) = evaluate(
            AccessPlane.USB_HOST_MASS_STORAGE,
            availability = planes(usbHostMassStorage = false),
        )
        assertEquals(CapabilityStatus.UNSUPPORTED, usbUnsupported)
        assertEquals("usb_host_unavailable", usbReason)
    }
}
