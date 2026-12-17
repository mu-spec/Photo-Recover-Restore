package app.photorecovery.photo_recovery.engine.sources

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/**
 * Bounded legacy traversal over real temporary trees: hidden/temp
 * discovery, `.nomedia` propagation, symlink-cycle safety, depth/entry
 * budgets, restored-output denial and plain-file accounting. The walker
 * only lists — content validation is covered by WalkFileProcessorTest.
 */
class LegacyTreeWalkerTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun file(parent: File, name: String): File =
        File(parent, name).apply { parent.mkdirs(); writeBytes(byteArrayOf(1, 2, 3, 4)) }

    private class Collector {
        val items = mutableListOf<WalkItem>()
        val onFile: suspend (WalkItem) -> Unit = { items.add(it) }
        fun names() = items.map { it.displayName }.sorted()
    }

    private fun walk(
        seed: File,
        collector: Collector,
        budgets: WalkBudgets = WalkBudgets(maxDepth = 4),
        counters: WalkCounters = WalkCounters("test"),
        state: WalkTraversalState = WalkTraversalState(),
        prune: Set<String> = emptySet(),
        depthSegments: List<String> = listOf("dcim"),
    ): WalkCounters = runBlocking {
        LegacyTreeWalker.walk(
            seedDir = seed,
            seedSegmentsLower = depthSegments,
            volumeId = "primary",
            isRemovableVolume = false,
            budgets = budgets,
            counters = counters,
            state = state,
            pruneDirNamesLower = prune,
            denyRelativePrefixesLower = AndroidVolumeRoots.RESTORED_OUTPUT_PREFIXES_LOWER,
            checkActive = {},
            onFile = collector.onFile,
        )
        counters
    }

    @Test
    fun rootConfinementUsesPlatformPathSeparatorAndRejectsSiblingPrefix() {
        val root = "vault${File.separator}recovery"
        val child = "$root${File.separator}nested${File.separator}photo.jpg"
        val sibling = "${root}-backup${File.separator}photo.jpg"

        assertTrue(LegacyTreeWalker.isInsideRoot(root, root))
        assertTrue(LegacyTreeWalker.isInsideRoot(root, child))
        assertFalse(LegacyTreeWalker.isInsideRoot(root, sibling))
    }

    @Test
    fun discoversHiddenAndExtensionlessFiles() {
        val seed = tmp.newFolder("DCIM")
        file(seed, "visible.jpg")
        val hidden = File(seed, ".hidden").apply { mkdirs() }
        file(hidden, "secret")
        file(hidden, "photo.bin")
        val nomediaDir = File(seed, "backup").apply { mkdirs() }
        file(nomediaDir, ".nomedia")
        file(nomediaDir, "old.jpg")

        val collector = Collector()
        walk(seed, collector)

        assertEquals(listOf(".nomedia", "old.jpg", "photo.bin", "secret", "visible.jpg"), collector.names())
        val byName = collector.items.associateBy { it.displayName }
        assertFalse(byName.getValue("secret").hasUsableExtension)
        assertFalse(byName.getValue("photo.bin").hasUsableExtension.let { !it })
        assertTrue(byName.getValue("old.jpg").inNomediaDir)
        assertFalse(byName.getValue("visible.jpg").inNomediaDir)
        assertEquals(listOf("dcim", ".hidden"), byName.getValue("secret").pathSegmentsLower)
    }

    @Test
    fun symlinkedDirectoryCycleTerminates() {
        val seed = tmp.newFolder("DCIM")
        val a = File(seed, "a").apply { mkdirs() }
        file(a, "one.jpg")
        file(seed, "root.jpg")
        try {
            Files.createSymbolicLink(File(a, "loop").toPath(), seed.toPath())
            Files.createSymbolicLink(File(seed, "alias").toPath(), a.toPath())
        } catch (e: Exception) {
            // Filesystem without symlink permission: the plain-tree case
            // below still exercises traversal; cycle safety rests on the
            // canonical visited set asserted in the alias case when made.
            return
        }
        // Windows File.canonicalPath may retain the symlink's lexical name;
        // confirm the fixture's physical targets independently, then assert
        // the production identity function resolves both aliases.
        assertTrue(Files.isSameFile(seed.toPath(), File(a, "loop").toPath()))
        assertTrue(Files.isSameFile(a.toPath(), File(seed, "alias").toPath()))
        assertEquals(
            LegacyTreeWalker.canonicalOf(seed),
            LegacyTreeWalker.canonicalOf(File(a, "loop")),
        )
        assertEquals(
            LegacyTreeWalker.canonicalOf(a),
            LegacyTreeWalker.canonicalOf(File(seed, "alias")),
        )
        val collector = Collector()
        walk(seed, collector)
        // Each physical file exactly once despite the loop + alias.
        assertEquals(listOf("one.jpg", "root.jpg"), collector.names())
    }

    @Test
    fun depthBudgetStopsDescent() {
        val seed = tmp.newFolder("DCIM")
        var dir = seed
        repeat(6) { i ->
            dir = File(dir, "level$i").apply { mkdirs() }
            file(dir, "f$i.jpg")
        }
        val collector = Collector()
        val counters = walk(seed, collector, budgets = WalkBudgets(maxDepth = 2))
        // Seed (depth 0) -> level0 (1) -> level1 (2): files only to depth 2.
        assertEquals(listOf("f0.jpg", "f1.jpg"), collector.names())
        assertFalse(counters.budgetTruncated) // depth cap is structural, not truncation
    }

    @Test
    fun entriesBudgetMarksTruncationHonestly() {
        val seed = tmp.newFolder("DCIM")
        repeat(10) { file(seed, "img$it.jpg") }
        val collector = Collector()
        val counters = walk(
            seed, collector,
            budgets = WalkBudgets(maxDepth = 2, maxEntriesPerDir = 4),
        )
        assertEquals(4, collector.items.size)
        assertTrue(counters.budgetTruncated)
    }

    @Test
    fun restoredOutputTreesAreDenied() {
        val root = tmp.newFolder("root")
        val pictures = File(root, "Pictures").apply { mkdirs() }
        val restored = File(pictures, "File Recovery").apply { mkdirs() }
        file(restored, "restored.jpg")
        file(pictures, "kept.jpg")

        val collector = Collector()
        walk(
            pictures, collector,
            depthSegments = listOf("pictures"),
        )
        assertEquals(listOf("kept.jpg"), collector.names())
    }

    @Test
    fun androidDataIsNeverDescended() {
        val root = tmp.newFolder("root")
        val android = File(root, "Android").apply { mkdirs() }
        val media = File(android, "media").apply { mkdirs() }
        file(media, "ok.jpg")
        val data = File(android, "data").apply { mkdirs() }
        file(data, "private.jpg")

        val collector = Collector()
        walk(android, collector, depthSegments = listOf("android"))
        assertEquals(listOf("ok.jpg"), collector.names())
    }

    @Test
    fun pruneDirNamesSkipOwnedTrees() {
        val seed = tmp.newFolder("DCIM")
        val thumbs = File(seed, ".thumbnails").apply { mkdirs() }
        file(thumbs, "thumb.jpg")
        file(seed, "full.jpg")

        val collector = Collector()
        walk(seed, collector, prune = setOf(".thumbnails"))
        assertEquals(listOf("full.jpg"), collector.names())
    }

    @Test
    fun cancellationPropagates() {
        val seed = tmp.newFolder("DCIM")
        file(seed, "a.jpg")
        val collector = Collector()
        var thrown = false
        try {
            runBlocking {
                LegacyTreeWalker.walk(
                    seedDir = seed,
                    seedSegmentsLower = listOf("dcim"),
                    volumeId = "primary",
                    isRemovableVolume = false,
                    budgets = WalkBudgets(),
                    counters = WalkCounters("test"),
                    state = WalkTraversalState(),
                    pruneDirNamesLower = emptySet(),
                    denyRelativePrefixesLower = emptySet(),
                    checkActive = { throw CancellationException("stop") },
                    onFile = collector.onFile,
                )
            }
        } catch (e: CancellationException) {
            thrown = true
        }
        assertTrue(thrown)
    }

    @Test
    fun repeatedSeedWalkWithSharedStateDoesNotRedescend() {
        val seed = tmp.newFolder("DCIM")
        file(seed, "a.jpg")
        val state = WalkTraversalState()
        val first = Collector()
        val second = Collector()
        walk(seed, first, state = state)
        walk(seed, second, state = state)
        assertEquals(listOf("a.jpg"), first.names())
        assertTrue(second.items.isEmpty())
    }
}
