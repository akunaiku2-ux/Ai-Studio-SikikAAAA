package app.aistudio.mobile.ui

import app.aistudio.mobile.contract.ArtifactFile
import org.junit.Assert.assertEquals
import org.junit.Test

class ArtifactTreeTest {
    @Test fun groupsFoldersAndHidesCollapsedChildren() {
        val files = listOf("src/main/A.kt", "src/main/B.kt", "README.md").map { ArtifactFile(it, null, "") }
        assertEquals(listOf("README.md", "src", "src/main"), artifactTree(files, setOf("src/main")).map { it.path })
        assertEquals(listOf(0, 0, 1, 2, 2), artifactTree(files, emptySet()).map { it.depth })
    }

    @Test fun excludesAbsoluteAndTraversalPaths() {
        val files = listOf("../invalid", "/invalid", "src/./invalid", "valid").map { ArtifactFile(it, null, "") }
        assertEquals(listOf("valid"), artifactTree(files, emptySet()).map { it.path })
    }

    @Test fun emptyInputAndUnknownClosedPathsChangeNothing() {
        assertEquals(emptyList<ArtifactEntry>(), artifactTree(emptyList(), emptySet()))
        val files = listOf("README.md").map { ArtifactFile(it, null, "") }
        // Folder yang tidak ada dan path file dalam closed tidak berpengaruh:
        // pemeriksaan closed hanya berlaku pada entri folder.
        assertEquals(
            listOf(ArtifactEntry("README.md", "README.md", 0, false)),
            artifactTree(files, setOf("tidak-ada", "README.md")),
        )
    }

    @Test fun fileAndFolderSharingTheSamePathBothAppear() {
        val files = listOf("a/b.txt", "a").map { ArtifactFile(it, null, "") }
        assertEquals(
            listOf(
                ArtifactEntry("a", "a", 0, false),
                ArtifactEntry("a", "a", 0, true),
                ArtifactEntry("a/b.txt", "b.txt", 1, false),
            ),
            artifactTree(files, emptySet()),
        )
    }
}
