package org.wolfnative.sample;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** Writes a save so that the file always holds a whole game: the previous one until the new one is on the disk. */
final class SaveFile {
    private SaveFile() {}

    /** On any failure the old file is untouched and the exception says why. */
    static void replace(File file, byte[] content) throws IOException {
        Files.createDirectories(file.getParentFile().toPath());
        // Same folder (an atomic move needs the same volume) and a fixed name: one left by a killed app is reused.
        File temp = new File(file.getParentFile(), "." + file.getName() + ".tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(content);
                out.flush();
                out.getFD().sync();
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            temp.delete();
        }
    }
}
