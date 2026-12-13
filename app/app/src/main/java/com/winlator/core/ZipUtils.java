package com.winlator.core;

import android.content.Context;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipFile;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Enumeration;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

public abstract class ZipUtils {
    private static final int MAX_ENTRIES = 4096;
    private static final long MAX_EXTRACTED_BYTES = 1024L * 1024 * 1024;

    private static void addFile(ZipOutputStream zip, File file, String entryName) {
        try {
            ZipEntry entry = new ZipEntry(entryName);
            entry.setTime(file.lastModified());
            zip.putNextEntry(entry);

            try (BufferedInputStream inStream = new BufferedInputStream(new FileInputStream(file), StreamUtils.BUFFER_SIZE)) {
                StreamUtils.copy(inStream, zip);
            }
        }
        catch (Exception e) {}
    }

    private static void addDirectory(ZipOutputStream zip, File folder, String basePath) throws IOException {
        File[] files = folder.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (FileUtils.isSymlink(file)) continue;
            if (file.isDirectory()) {
                String entryName = basePath+file.getName() + "/";
                ZipEntry entry = new ZipEntry(entryName);
                entry.setTime(file.lastModified());
                zip.putNextEntry(entry);
                addDirectory(zip, file, entryName);
            }
            else addFile(zip, file, basePath+file.getName());
        }
    }

    public static void compress(File file, File destination) {
        compress(new File[]{file}, destination);
    }

    public static void compress(File[] files, File destination) {
        try {
            try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(new FileOutputStream(destination), StreamUtils.BUFFER_SIZE))) {
                for (File file : files) {
                    if (FileUtils.isSymlink(file)) continue;
                    if (file.isDirectory()) {
                        String basePath = file.getName() + "/";
                        zip.putNextEntry(new ZipEntry(basePath));
                        addDirectory(zip, file, basePath);
                    }
                    else addFile(zip, file, file.getName());
                }
            }
        }
        catch (IOException e) {}
    }

    public static boolean extract(File source, File destination) {
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(source), StreamUtils.BUFFER_SIZE))) {
            ZipEntry entry;
            int entries = 0;
            long extracted = 0;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("Too many archive entries");
                File file = getSafeEntryFile(destination, entry.getName());

                File parent = file.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();

                if (entry.isDirectory()) {
                    if (!file.isDirectory()) file.mkdirs();
                }
                else {
                    try (BufferedOutputStream outStream = new BufferedOutputStream(new FileOutputStream(file), StreamUtils.BUFFER_SIZE)) {
                        extracted += copyBounded(zip, outStream, MAX_EXTRACTED_BYTES - extracted);
                        zip.closeEntry();
                    }
                    catch (IOException e) {
                        throw e;
                    }
                    catch (Exception e) {}
                }

                if (file.exists()) FileUtils.chmod(file, 0771);
            }
            return true;
        }
        catch (Exception e) {
            return false;
        }
    }

    public static void extract(Context context, String assetFile, File destination) {
        try (ZipInputStream zip = new ZipInputStream(context.getAssets().open(assetFile))) {
            ZipEntry entry;
            int entries = 0;
            long extracted = 0;
            while ((entry = zip.getNextEntry()) != null) {
                if (++entries > MAX_ENTRIES) throw new IOException("Too many archive entries");
                File file = getSafeEntryFile(destination, entry.getName());

                File parent = file.getParentFile();
                if (parent != null && !parent.isDirectory()) parent.mkdirs();

                if (entry.isDirectory()) {
                    if (!file.isDirectory()) file.mkdirs();
                }
                else {
                    try (BufferedOutputStream outStream = new BufferedOutputStream(new FileOutputStream(file), StreamUtils.BUFFER_SIZE)) {
                        extracted += copyBounded(zip, outStream, MAX_EXTRACTED_BYTES - extracted);
                        zip.closeEntry();
                    }
                }

                if (file.exists()) FileUtils.chmod(file, 0771);
            }
        }
        catch (IOException e) {
            e.printStackTrace();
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

    private static File getSafeEntryFile(File destination, String entryName) throws IOException {
        File root = destination.getCanonicalFile();
        File target = new File(root, entryName).getCanonicalFile();
        String rootPath = root.getPath();
        if (!target.getPath().startsWith(rootPath + File.separator) && !target.equals(root)) {
            throw new IOException("Archive entry escapes the destination");
        }
        return target;
    }

    public static byte[] read(File source, String localPath) {
        try {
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

            try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(new FileInputStream(source), StreamUtils.BUFFER_SIZE))) {
                ZipEntry entry;
                while ((entry = zip.getNextEntry()) != null) {
                    String entryName = entry.getName();
                    boolean match = pathIsSuffix ? entryName.endsWith(localPath) : (pathIsPrefix ? entryName.startsWith(localPath) : entryName.equals(localPath));

                    if (match && !entry.isDirectory()) {
                        StreamUtils.copy(zip, dataOutputStream);
                        zip.closeEntry();
                        return dataOutputStream.toByteArray();
                    }
                }
            }

            return null;
        }
        catch (Exception e) {
            return null;
        }
    }

    public static byte[] readFirst(File source, AtomicReference<String> outfilename) {
        try {
            ByteArrayOutputStream dataOutputStream = new ByteArrayOutputStream();

            ZipFile zipFile = new ZipFile(source);
            Enumeration<ZipArchiveEntry> entries = zipFile.getEntries();
            while (entries.hasMoreElements()) {
                ZipArchiveEntry entry = entries.nextElement();
                if (!entry.isDirectory() && !entry.isUnixSymlink()) {
                    if (outfilename != null) outfilename.set(entry.getName());
                    try (InputStream inStream = zipFile.getInputStream(entry);
                         BufferedOutputStream outStream = new BufferedOutputStream(dataOutputStream, StreamUtils.BUFFER_SIZE)) {
                        if (!StreamUtils.copy(inStream, outStream)) return null;
                    }

                    return dataOutputStream.toByteArray();
                }
            }

            zipFile.close();
            return null;
        }
        catch (Exception e) {
            return null;
        }
    }
}