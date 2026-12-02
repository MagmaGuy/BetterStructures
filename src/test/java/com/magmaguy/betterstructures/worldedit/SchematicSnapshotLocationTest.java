package com.magmaguy.betterstructures.worldedit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/** Schematic snapshots stay out of the JVM temp directory, which hosted panels keep small. */
final class SchematicSnapshotLocationTest {
    @Test
    void snapshotIsCreatedInsideThePluginFolder(@TempDir Path directory) throws Exception {
        File snapshotFolder = directory.resolve("snapshots").toFile();
        Path snapshot = SchematicDiskCache.createSnapshotFile(snapshotFolder, ".schem");
        try {
            assertEquals(snapshotFolder.toPath(), snapshot.getParent());
            assertTrue(snapshot.getFileName().toString().endsWith(".schem"));
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    @Test
    void unusableSnapshotFolderFallsBackToTempDirectory(@TempDir Path directory) throws Exception {
        Path blocker = directory.resolve("snapshots");
        Files.write(blocker, new byte[] {1});
        Path snapshot = SchematicDiskCache.createSnapshotFile(blocker.toFile(), ".schem");
        try {
            assertEquals(Path.of(System.getProperty("java.io.tmpdir")).toRealPath(),
                    snapshot.getParent().toRealPath());
        } finally {
            Files.deleteIfExists(snapshot);
        }
    }

    @Test
    void onlyOldSnapshotsAreRemoved(@TempDir Path directory) throws Exception {
        Path folder = Files.createDirectory(directory.resolve("snapshots"));
        Path abandoned = Files.write(folder.resolve("source-old.schem"), new byte[] {1});
        Path inUse = Files.write(folder.resolve("source-new.schem"), new byte[] {2});
        abandoned.toFile().setLastModified(System.currentTimeMillis() - 2 * 60 * 60 * 1000L);

        SchematicDiskCache.removeAbandonedSnapshots(folder.toFile());

        assertFalse(Files.exists(abandoned));
        assertTrue(Files.exists(inUse));
    }
}
