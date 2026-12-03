package dev.fluwy.app.agent

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FileListMissingDirTest {
    @Test fun createsOnlyKnownOutputFolders() {
        assertTrue(FileListMissingDir.shouldCreate("downloads"))
        assertTrue(FileListMissingDir.shouldCreate("/root/workspace/Downloads/pdfs"))
        assertFalse(FileListMissingDir.shouldCreate("projeto/src"))
        assertFalse(FileListMissingDir.shouldCreate("downloads/../../etc"))
        assertFalse(FileListMissingDir.shouldCreate(""))
    }
}
