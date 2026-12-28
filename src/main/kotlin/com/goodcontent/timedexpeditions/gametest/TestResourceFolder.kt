package com.goodcontent.timedexpeditions.gametest

import java.net.URI
import java.nio.file.FileSystemAlreadyExistsException
import java.nio.file.FileSystems
import java.nio.file.Path

internal class TestResourceFolder(val path: Path, private val closeAction: () -> Unit) : AutoCloseable {
    override fun close() = closeAction()
}

internal fun openResourceFolder(uri: URI, folder: String): TestResourceFolder {
    if (uri.scheme != "jar") return TestResourceFolder(Path.of(uri)) {}
    val fileSystem = try {
        FileSystems.newFileSystem(uri, emptyMap<String, Any>())
    } catch (_: FileSystemAlreadyExistsException) {
        val borrowed = FileSystems.getFileSystem(uri)
        return TestResourceFolder(borrowed.getPath("/$folder")) {}
    }
    return try {
        TestResourceFolder(fileSystem.getPath("/$folder")) { fileSystem.close() }
    } catch (failure: Throwable) {
        try { fileSystem.close() } catch (close: Throwable) { failure.addSuppressed(close) }
        throw failure
    }
}
