package android.system;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/** Linux JVMs expose /proc/self/fd just like Android. */
public final class Os {
    public static String readlink(String path) throws IOException {
        return Files.readSymbolicLink(Path.of(path)).toString();
    }
}
