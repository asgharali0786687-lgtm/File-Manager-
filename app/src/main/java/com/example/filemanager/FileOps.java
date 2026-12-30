package com.example.filemanager;

import java.io.File;
import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;

/** File operations. No Android imports, so they can be tested on any computer. */
public final class FileOps {
    private FileOps() {}

    /** A name in dir that is not taken yet: "a.txt", then "a (1).txt", ... */
    public static File freeName(File dir, String name) {
        File f = new File(dir, name);
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS); i++)
            f = new File(dir, base + " (" + i + ")" + ext);
        return f;
    }

    public static boolean validName(String n) {
        return !n.isEmpty() && !n.equals(".") && !n.equals("..") && n.indexOf('/') < 0;
    }

    /** Copies a file or folder into dir without overwriting anything. */
    public static File copy(File src, File dir) throws IOException {
        if (src.isDirectory() && (dir.getCanonicalPath() + "/").startsWith(src.getCanonicalPath() + "/"))
            throw new IOException("Can't put a folder inside itself");
        File dest = freeName(dir, src.getName());
        final Path from = src.toPath(), to = dest.toPath();
        try {
            Files.walkFileTree(from, new SimpleFileVisitor<Path>() {
                @Override public FileVisitResult preVisitDirectory(Path d, BasicFileAttributes a) throws IOException {
                    Files.createDirectory(to.resolve(from.relativize(d)));
                    return FileVisitResult.CONTINUE;
                }
                @Override public FileVisitResult visitFile(Path f, BasicFileAttributes a) throws IOException {
                    Files.copy(f, to.resolve(from.relativize(f)), LinkOption.NOFOLLOW_LINKS);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            try { delete(dest); } catch (IOException ignored) {}
            throw e;
        }
        return dest;
    }

    public static File move(File src, File dir) throws IOException {
        if (src.getParentFile().getCanonicalFile().equals(dir.getCanonicalFile())) return src;
        if (src.isDirectory() && (dir.getCanonicalPath() + "/").startsWith(src.getCanonicalPath() + "/"))
            throw new IOException("Can't put a folder inside itself");
        File dest = freeName(dir, src.getName());
        if (src.renameTo(dest)) return dest;
        // Different storage: copy first, delete the original only after the copy succeeded.
        File copied = copy(src, dir);
        delete(src);
        return copied;
    }

    /** Deletes a file or folder. Links are removed, never followed. */
    public static void delete(File f) throws IOException {
        if (!Files.exists(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return;
        Files.walkFileTree(f.toPath(), new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path p, BasicFileAttributes a) throws IOException {
                Files.delete(p);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path d, IOException e) throws IOException {
                if (e != null) throw e;
                Files.delete(d);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
