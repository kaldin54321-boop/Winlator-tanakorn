package com.winlator.core;

import android.content.Context;
import android.net.Uri;
import android.system.Os;

import org.apache.commons.compress.archivers.ArchiveInputStream;
import org.apache.commons.compress.archivers.ArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveEntry;
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream;
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream;
import org.apache.commons.compress.archivers.tar.TarConstants;
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream;
import org.apache.commons.compress.compressors.xz.XZCompressorOutputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream;
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorOutputStream;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.atomic.AtomicLong;

public abstract class TarCompressorUtils {
    public enum Type {XZ, ZSTD}

    public interface OnExtractFileListener {
        File onExtractFile(File destination, long size);
    }

    private static void addFile(ArchiveOutputStream tar, File file, String entryName) {
        try {
            tar.putArchiveEntry(tar.createArchiveEntry(file, entryName));
            try (BufferedInputStream inStream = new BufferedInputStream(new FileInputStream(file), StreamUtils.BUFFER_SIZE)) {
                StreamUtils.copy(inStream, tar);
            }
            tar.closeArchiveEntry();
        }
        catch (Exception e) {}
    }

    private static void addLinkFile(ArchiveOutputStream tar, File file, String entryName) {
        try {
            TarArchiveEntry entry = new TarArchiveEntry(entryName, TarConstants.LF_SYMLINK);
            entry.setLinkName(FileUtils.readSymlink(file));
            tar.putArchiveEntry(entry);
            tar.closeArchiveEntry();
        }
        catch (Exception e) {}
    }

    private static void addDirectory(ArchiveOutputStream tar, File folder, String basePath) throws IOException {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (FileUtils.isSymlink(file)) {
                addLinkFile(tar, file, basePath+file.getName());
            }
            else if (file.isDirectory()) {
                String entryName = basePath+file.getName() + "/";
                tar.putArchiveEntry(tar.createArchiveEntry(folder, entryName));
                tar.closeArchiveEntry();
                addDirectory(tar, file, entryName);
            }
            else addFile(tar, file, basePath+file.getName());
        }
    }

    public static void compress(Type type, File file, File destination) {
        compress(type, file, destination, 3);
    }

    public static void compress(Type type, File file, File destination, int level) {
        compress(type, new File[]{file}, destination, level);
    }

    public static void compress(Type type, File[] files, File destination, int level) {
        try (OutputStream outStream = getCompressorOutputStream(type, destination, level);
             TarArchiveOutputStream tar = new TarArchiveOutputStream(outStream)) {
            tar.setLongFileMode(TarArchiveOutputStream.LONGFILE_GNU);
            boolean skipFirstEntry = files.length == 1 && files[0].getName().equals(".");
            for (File file : files) {
                if (FileUtils.isSymlink(file)) {
                    addLinkFile(tar, file, file.getName());
                }
                else if (file.isDirectory()) {
                    String basePath = "";
                    if (!skipFirstEntry) {
                        basePath = file.getName() + "/";
                        tar.putArchiveEntry(tar.createArchiveEntry(file, basePath));
                        tar.closeArchiveEntry();
                    }
                    addDirectory(tar, file, basePath);
                }
                else addFile(tar, file, file.getName());
            }
            tar.finish();
        }
        catch (IOException e) {}
    }

    public static boolean extract(Type type, Context context, String assetFile, File destination) {
        return extract(type, context, assetFile, destination, null);
    }

    public static boolean extract(Type type, Context context, String assetFile, File destination, OnExtractFileListener onExtractFileListener) {
        try {
            return extract(type, context.getAssets().open(assetFile), destination, onExtractFileListener);
        }
        catch (IOException e) {
            return false;
        }
    }

    public static boolean extract(Type type, Context context, Uri source, File destination) {
        return extract(type, context, source, destination, null);
    }

    public static boolean extract(Type type, Context context, Uri source, File destination, OnExtractFileListener onExtractFileListener) {
        if (source == null) return false;
        try {
            return extract(type, context.getContentResolver().openInputStream(source), destination, onExtractFileListener);
        }
        catch (FileNotFoundException e) {
            return false;
        }
    }

    public static boolean extract(Type type, File source, File destination) {
        return extract(type, source, destination, null);
    }

    public static boolean extract(Type type, File source, File destination, OnExtractFileListener onExtractFileListener) {
        return extract(type, source, destination, onExtractFileListener, Long.MAX_VALUE, Integer.MAX_VALUE);
    }

    public static boolean extract(Type type, File source, File destination, OnExtractFileListener onExtractFileListener,
                                  long maxExtractedBytes, int maxEntries) {
        if (source == null || !source.isFile()) return false;
        try {
            return extract(type, new BufferedInputStream(new FileInputStream(source), StreamUtils.BUFFER_SIZE),
                destination, onExtractFileListener, maxExtractedBytes, maxEntries);
        }
        catch (FileNotFoundException e) {
            return false;
        }
    }

    private static boolean extract(Type type, InputStream source, File destination, OnExtractFileListener onExtractFileListener) {
        return extract(type, source, destination, onExtractFileListener, Long.MAX_VALUE, Integer.MAX_VALUE);
    }

    private static boolean extract(Type type, InputStream source, File destination, OnExtractFileListener onExtractFileListener,
                                   long maxExtractedBytes, int maxEntries) {
        if (source == null) return false;
        try (InputStream inStream = getCompressorInputStream(type, source);
             ArchiveInputStream tar = new TarArchiveInputStream(inStream)) {
            // GNU tar stores duplicated Wine files (Kron4ek builds ship many)
            // as hardlink entries. They carry no data, so they must be
            // re-linked to their already-extracted target afterwards;
            // extracting them as regular files would leave 0-byte DLLs behind
            // and Wine would die with an instant silent SIGSEGV (status 139).
            java.util.ArrayList<String[]> pendingHardLinks = new java.util.ArrayList<>();
            TarArchiveEntry entry;
            int entryCount = 0;
            long declaredBytes = 0;
            long extractedBytes = 0;
            while ((entry = (TarArchiveEntry)tar.getNextEntry()) != null) {
                if (++entryCount > maxEntries) return false;
                if (entry.getSize() > 0) {
                    if (entry.getSize() > maxExtractedBytes - declaredBytes) return false;
                    declaredBytes += entry.getSize();
                }
                if (!tar.canReadEntryData(entry)) {
                    // Hardlink entries have no data but are still readable
                    // metadata; handle them below instead of skipping.
                    if (!entry.isLink()) continue;
                }
                File file = getSafeEntryFile(destination, entry.getName());

                if (onExtractFileListener != null) {
                    file = onExtractFileListener.onExtractFile(file, entry.getSize());
                    if (file == null) continue;
                }

                if (entry.isDirectory()) {
                    if (!file.isDirectory()) file.mkdirs();
                }
                else if (entry.isLink()) {
                    // Defer: the link target may not have been extracted yet.
                    pendingHardLinks.add(new String[]{file.getAbsolutePath(), entry.getLinkName()});
                }
                else {
                    if (entry.isSymbolicLink()) {
                        FileUtils.symlink(getSafeSymlinkName(destination, file, entry.getLinkName()), file.getAbsolutePath());
                    }
                    else {
                        File parent = file.getParentFile();
                        if (parent != null && !parent.isDirectory()) parent.mkdirs();
                        try (BufferedOutputStream outStream = new BufferedOutputStream(new FileOutputStream(file), StreamUtils.BUFFER_SIZE)) {
                            long copied = copyBounded(tar, outStream, maxExtractedBytes - extractedBytes);
                            if (copied < 0) return false;
                            extractedBytes += copied;
                        }
                    }
                }

                FileUtils.chmod(file, 0771);
            }
            // Resolve deferred hardlinks now that all regular files exist.
            for (String[] link : pendingHardLinks) {
                File linkFile = new File(link[0]);
                String rawTarget = link[1] != null ? link[1] : "";
                // GNU tar writes archive-relative targets, but never trust a
                // leading "/" (would escape the destination) or "./" prefix.
                while (rawTarget.startsWith("/")) rawTarget = rawTarget.substring(1);
                while (rawTarget.startsWith("./")) rawTarget = rawTarget.substring(2);
                File linkTarget = getSafeEntryFile(destination, rawTarget);
                File parent = linkFile.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();
                linkFile.delete();
                boolean linked = false;
                try {
                    Os.link(linkTarget.getAbsolutePath(), linkFile.getAbsolutePath());
                    linked = linkFile.isFile();
                }
                catch (Exception e) {
                    linked = false;
                }
                if (!linked && linkTarget.isFile()) {
                    // Same filesystem link failed (or target still missing):
                    // fall back to a full copy so Wine never sees a 0-byte file.
                    FileUtils.copy(linkTarget, linkFile);
                }
                FileUtils.chmod(linkFile, 0771);
            }
            return true;
        }
        catch (IOException e) {
            return false;
        }
    }

    private static long copyBounded(InputStream in, OutputStream out, long remaining) throws IOException {
        if (remaining <= 0) throw new IOException("Archive expands beyond the allowed size");
        byte[] buffer = new byte[StreamUtils.BUFFER_SIZE];
        long total = 0;
        int read;
        while ((read = in.read(buffer)) != -1) {
            total += read;
            if (total > remaining) throw new IOException("Archive expands beyond the allowed size");
            out.write(buffer, 0, read);
        }
        out.flush();
        return total;
    }

    private static String getSafeSymlinkName(File destination, File linkFile, String linkName) throws IOException {
        if (linkName == null || linkName.isEmpty() || linkName.matches("^[A-Za-z]:.*")) {
            throw new IOException("Unsafe archive symlink");
        }
        String normalized = linkName.replace('\\', '/');
        File parent = linkFile.getParentFile();
        File target;
        if (normalized.startsWith("/")) target = new File(destination, normalized.substring(1));
        else target = new File(parent, normalized);
        File root = destination.getCanonicalFile();
        File canonicalTarget = target.getCanonicalFile();
        if (!canonicalTarget.equals(root) && !canonicalTarget.getPath().startsWith(root.getPath() + File.separator)) {
            throw new IOException("Archive symlink escapes the destination");
        }
        if (!normalized.startsWith("/")) return normalized;
        String relative = parent.getCanonicalFile().toPath().relativize(canonicalTarget.toPath()).toString();
        relative = relative.replace(File.separatorChar, '/');
        return relative.isEmpty() ? "." : relative;
    }

    private static File getSafeEntryFile(File destination, String entryName) throws IOException {
        File root = destination.getCanonicalFile();
        File target = new File(root, entryName).getCanonicalFile();
        if (!target.equals(root) && !target.getPath().startsWith(root.getPath() + File.separator)) {
            throw new IOException("Archive entry escapes the destination");
        }
        return target;
    }

    public static long getContentLength(Type type, Context context, String assetFile, File destination) {
        AtomicLong totalSizeRef = new AtomicLong();
        extract(type, context, assetFile, destination, (file, size) -> {
            totalSizeRef.addAndGet(size);
            return null;
        });
        return totalSizeRef.get();
    }

    public static byte[] read(Type type, File source, String localPath) {
        boolean pathIsPrefix = false;
        boolean pathIsSuffix = false;

        if (localPath.startsWith("*")) {
            pathIsSuffix = true;
        }
        else if (localPath.endsWith("*")) {
            pathIsPrefix = true;
        }

        localPath = localPath.replace("*", "");
        ByteArrayOutputStream dataOutputStream = new ByteArrayOutputStream();

        try (InputStream inStream = getCompressorInputStream(type, new BufferedInputStream(new FileInputStream(source), StreamUtils.BUFFER_SIZE));
             ArchiveInputStream tar = new TarArchiveInputStream(inStream)) {
            TarArchiveEntry entry;
            while ((entry = (TarArchiveEntry)tar.getNextEntry()) != null) {
                if (!tar.canReadEntryData(entry)) continue;
                String entryName = entry.getName();
                boolean match = pathIsSuffix ? entryName.endsWith(localPath) : (pathIsPrefix ? entryName.startsWith(localPath) : entryName.equals(localPath));

                if (match && !entry.isDirectory() && !entry.isSymbolicLink()) {
                    try (BufferedOutputStream outStream = new BufferedOutputStream(dataOutputStream, StreamUtils.BUFFER_SIZE)) {
                        if (!StreamUtils.copy(tar, outStream)) return null;
                    }
                    return dataOutputStream.toByteArray();
                }
            }
            return null;
        }
        catch (IOException e) {
            return null;
        }
    }

    private static InputStream getCompressorInputStream(Type type, InputStream source) throws IOException {
        if (type == Type.XZ) {
            return new XZCompressorInputStream(source);
        }
        else if (type == Type.ZSTD) {
            return new ZstdCompressorInputStream(source);
        }
        return null;
    }

    private static OutputStream getCompressorOutputStream(Type type, File destination, int level) throws IOException {
        if (type == Type.XZ) {
            return new XZCompressorOutputStream(new BufferedOutputStream(new FileOutputStream(destination), StreamUtils.BUFFER_SIZE), level);
        }
        else if (type == Type.ZSTD) {
            return new ZstdCompressorOutputStream(new BufferedOutputStream(new FileOutputStream(destination), StreamUtils.BUFFER_SIZE), level);
        }
        return null;
    }
}
