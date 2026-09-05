package io.github.chance722.modelgen.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SafeFileWriterTest {

    @TempDir
    Path tempDir;

    @Test
    void createsNewFiles() throws Exception {
        SafeFileWriter writer = new SafeFileWriter();
        SafeFileWriter.WriteResult result = writer.write(tempDir, Map.of(
                "req/A.ts", "content-a",
                "res/B.ts", "content-b"));

        assertEquals(2, result.created().size());
        assertEquals(0, result.updated().size());
        assertEquals(0, result.skipped().size());
        assertEquals("content-a", Files.readString(tempDir.resolve("req/A.ts")));
        assertEquals("content-b", Files.readString(tempDir.resolve("res/B.ts")));
    }

    @Test
    void unchangedContentIsSkipped() throws Exception {
        SafeFileWriter writer = new SafeFileWriter();
        writer.write(tempDir, Map.of("req/A.ts", "content-a"));
        Path file = tempDir.resolve("req/A.ts");
        long mtime = Files.getLastModifiedTime(file).toMillis();

        SafeFileWriter.WriteResult result = writer.write(tempDir, Map.of("req/A.ts", "content-a"));
        assertEquals(1, result.skipped().size());
        assertEquals(0, result.updated().size());
        assertEquals(mtime, Files.getLastModifiedTime(file).toMillis());
    }

    @Test
    void changedContentIsUpdated() throws Exception {
        SafeFileWriter writer = new SafeFileWriter();
        writer.write(tempDir, Map.of("req/A.ts", "content-a"));
        SafeFileWriter.WriteResult result = writer.write(tempDir, Map.of("req/A.ts", "content-a-v2"));
        assertEquals(1, result.updated().size());
        assertEquals("content-a-v2", Files.readString(tempDir.resolve("req/A.ts")));
    }

    @Test
    void pathTraversalIsRejected() {
        SafeFileWriter writer = new SafeFileWriter();
        try {
            writer.write(tempDir, Map.of("../evil.ts", "x"));
            throw new AssertionError("应当拒绝路径遍历");
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("非法输出路径"));
        }
    }
}
