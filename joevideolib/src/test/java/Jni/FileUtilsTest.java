package Jni;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import static org.junit.Assert.*;

public class FileUtilsTest {
    @Rule public TemporaryFolder temporary = new TemporaryFolder();

    @Test public void quotesWhitespaceApostrophesBackslashesAndUnicode() throws Exception {
        File file = new File(temporary.getRoot(), "nested/list.txt");
        FileUtils.writeConcatFile(Arrays.asList("/a b/视频.mp4", "/a'b.mp4", "/a\\b.mp4"), file);
        assertEquals("file '/a b/视频.mp4'\nfile '/a'\\''b.mp4'\nfile '/a\\b.mp4'\n",
                new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
        FileUtils.writeConcatFile(Collections.singletonList("/new.mp4"), file);
        assertEquals("file '/new.mp4'\n", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test public void rejectsLineInjectionWithoutTruncatingExistingFile() throws Exception {
        File file = temporary.newFile();
        Files.write(file.toPath(), "original".getBytes(StandardCharsets.UTF_8));
        for (String path : Arrays.asList("bad\nfile injected", "bad\rpath", "bad\0path")) {
            try {
                FileUtils.writeConcatFile(Collections.singletonList(path), file);
                fail("Expected IOException");
            } catch (IOException expected) { }
        }
        assertEquals("original", new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8));
    }

    @Test public void writeFailureIsPropagated() throws Exception {
        File parent = temporary.newFile();
        try {
            FileUtils.writeConcatFile(Collections.singletonList("/a.mp4"), new File(parent, "list.txt"));
            fail("Expected IOException");
        } catch (IOException expected) { }
    }
}
