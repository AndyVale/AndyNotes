package com.andyvale.notetaking.core.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryModelsTest {
    @Test
    fun truncateLibraryName_keepsWholeCharactersAtTheLimit() {
        val prefix = "a".repeat(MAX_LIBRARY_NAME_LENGTH - 1)
        val exact = prefix.dropLast(1) + "📚"
        assertEquals(exact, (exact + "more").truncateLibraryName())
        assertEquals(prefix, (prefix + "📚").truncateLibraryName())
        assertEquals(prefix + "b", (prefix + "bc").truncateLibraryName())
    }

    @Test
    fun descendantIds_includesNestedTreeButNotSiblings() {
        val folders = listOf(
            folder("courses", null),
            folder("physics", "courses"),
            folder("labs", "physics"),
            folder("personal", null),
        )

        assertEquals(setOf("courses", "physics", "labs"), folders.descendantIds("courses"))
    }

    @Test
    fun deepReverseOrderedTreeSupportsOverlappingRoots() {
        val folders = (20000 downTo 1).map { folder("$it", if (it == 1) null else "${it - 1}") }
        folders.requireValidHierarchy()
        assertEquals(19999, folders.descendantIds(setOf("2", "10000")).size)
        assertTrue(folders.descendantIds(emptySet()).isEmpty())
    }

    @Test
    fun disconnectedCycleAndMissingParentsAreRejected() {
        val root = folder("root", null)
        assertThrows(IllegalArgumentException::class.java) {
            listOf(root, folder("a", "b"), folder("b", "a")).requireValidHierarchy()
        }
        assertThrows(IllegalArgumentException::class.java) {
            listOf(root, folder("a", "absent")).requireValidHierarchy()
        }
    }

    @Test
    fun requireValidHierarchy_rejectsCycles() {
        val folders = listOf(folder("one", "two"), folder("two", "one"))

        val failure = assertThrows(IllegalArgumentException::class.java) {
            folders.requireValidHierarchy()
        }

        assertTrue(failure.message.orEmpty().contains("cycle"))
    }

    @Test
    fun normalizeLibraryName_rejectsControlCharactersAndLongNames() {
        assertEquals("Physics", normalizeLibraryName("  Physics  "))
        assertEquals(null, normalizeLibraryName("Physics\nprivate"))
        assertEquals(null, normalizeLibraryName("x".repeat(MAX_LIBRARY_NAME_LENGTH + 1)))
    }

    private fun folder(id: String, parentId: String?) = LibraryFolder(
        id = id,
        name = id.replaceFirstChar(Char::uppercase),
        parentId = parentId,
        createdAtEpochMillis = 0,
    )
}
