package app.photorecovery.photo_recovery.engine.sources

import app.photorecovery.photo_recovery.engine.model.FileCategory

/**
 * Collection configuration for the generalised MediaStore trash source
 * (Phase 3A).
 *
 * One trash pipeline (MATCH_ONLY query, independent IS_TRASHED=1
 * verification, expiry handling, per-volume assessment, genuine content
 * validation before publication) serves every MediaStore media collection;
 * only the collection, category and access requirement differ per config.
 *
 * Phase 3A status: [IMAGES] is implemented and operational. [VIDEO] and
 * [AUDIO] are prepared configurations — their engines land in Phase 4A.
 * They are deliberately **not registered** in the production registry, and
 * the source refuses to scan an unimplemented config. A prepared config is
 * architecture, never a recovery claim.
 */
data class MediaStoreTrashConfig(
    val sourceId: String,
    /** MediaStore collection key: "images", "video" or "audio". */
    val collectionKey: String,
    val category: FileCategory,
    val accessRequirement: AccessRequirement,
    val minSdk: Int = 30,
    val implemented: Boolean,
)

object MediaStoreTrashConfigs {

    val IMAGES = MediaStoreTrashConfig(
        sourceId = MediaStoreTrashSource.SOURCE_ID,
        collectionKey = "images",
        category = FileCategory.PHOTO,
        accessRequirement = AccessRequirement.FULL_PHOTO_ACCESS,
        implemented = true,
    )

    val VIDEO = MediaStoreTrashConfig(
        sourceId = "mediastore_trash_video",
        collectionKey = "video",
        category = FileCategory.VIDEO,
        accessRequirement = AccessRequirement.FULL_MEDIA_ACCESS,
        implemented = false,
    )

    val AUDIO = MediaStoreTrashConfig(
        sourceId = "mediastore_trash_audio",
        collectionKey = "audio",
        category = FileCategory.AUDIO,
        accessRequirement = AccessRequirement.FULL_MEDIA_ACCESS,
        implemented = false,
    )

    /** All prepared configs, in implementation order. */
    val all: List<MediaStoreTrashConfig> = listOf(IMAGES, VIDEO, AUDIO)
}
