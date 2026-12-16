package edu.dsh.ci;

import java.io.IOException;
import java.nio.file.Path;

/** Shared UTF-8 input conventions and validation diagnostics. */
final class DataFile {
    private DataFile() {}

    static String removeInitialBom(String line, int lineNumber) {
        return lineNumber == 1 && line.startsWith("\uFEFF") ? line.substring(1) : line;
    }

    static boolean isIgnored(String line) {
        return line.isBlank() || line.stripLeading().startsWith("#");
    }

    static IOException invalid(Path path, int lineNumber, String reason) {
        return new IOException(path + ":" + lineNumber + " " + reason);
    }
}
