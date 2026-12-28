package com.goodcontent.timedexpeditions.gametest

import java.net.URI
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.*
import org.junit.jupiter.api.io.TempDir

class TestResourceFolderTest {
    @TempDir lateinit var directory: Path

    @Test fun onlyClosesOwnedArchiveMount() {
        val fixture = directory.resolve("fixture.zip")
        ZipOutputStream(Files.newOutputStream(fixture)).use { zip ->
            zip.putNextEntry(ZipEntry("samples/entry.json"))
            zip.write("{}".encodeToByteArray())
            zip.closeEntry()
        }
        val root = URI.create("jar:${fixture.toUri()}")
        val resource = URI.create("$root!/samples")
        val owned = openResourceFolder(resource, "samples")
        val ownedFs = owned.path.fileSystem
        owned.use { assertEquals("{}", Files.readString(it.path.resolve("entry.json"))) }
        assertFalse(ownedFs.isOpen)
        FileSystems.newFileSystem(root, emptyMap<String, Any>()).use { owner ->
            openResourceFolder(resource, "samples").use {
                assertSame(owner, it.path.fileSystem)
                assertEquals("{}", Files.readString(it.path.resolve("entry.json")))
            }
            assertTrue(owner.isOpen)
        }
    }
}
