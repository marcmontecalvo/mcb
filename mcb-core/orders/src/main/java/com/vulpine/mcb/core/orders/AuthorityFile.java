package com.vulpine.mcb.core.orders;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.function.Supplier;

/** The {@link Authority} a file gives, read again when the file has changed: an edit counts at once, without a restart. */
public final class AuthorityFile implements Supplier<Authority> {
    private record Seen(FileTime time, long size) {}

    private final Path file;
    private Seen seen;
    private Authority read;

    /** @param file may be missing, or null for none at all */
    public AuthorityFile(Path file) { this.file = file; }

    @Override public synchronized Authority get() {
        var now = look();
        if (read == null || now == null || !now.equals(seen)) {
            read = Authority.read(file);
            seen = now;
        }
        return read;
    }

    private Seen look() {
        try {
            return file == null ? null : new Seen(Files.getLastModifiedTime(file), Files.size(file));
        } catch (IOException missing) {
            return null;
        }
    }
}
