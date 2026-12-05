package app.cetpractice.study;

import android.content.ContentResolver;
import android.net.Uri;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InterruptedIOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.file.Files;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.UUID;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class ArchiveImporter {
    static final String RELEASE = "https://github.com/o-Sakurajimamai-o/cet-practice/releases/tag/v1.5.0";
    private static final String DOWNLOAD = "https://github.com/o-Sakurajimamai-o/cet-practice/releases/download/v1.5.0/"
            + "CET-Practice-v1.5.0-Windows-x64-";
    private static final long MIB = 1024L * 1024;
    private static final long MAX_DATABASE = 512 * MIB;
    private static final long MAX_ARCHIVE = 2_560 * MIB;

    enum Edition {
        TEXT("NoAudio", "4abb942aa5ea5eedf4674b4e8385759a9c53ac1f3aac59e535e4e007edd49168", 46_603_132),
        AUDIO("WithAudio", "56e28651b1a36631ff43a0e22211c47e1a2bf8e1984632087939eafaa820cbd2", 825_900_729);

        final String filename;
        final String checksum;
        final long bytes;

        Edition(String name, String checksum, long bytes) {
            this.filename = DOWNLOAD + name + ".zip";
            this.checksum = checksum;
            this.bytes = bytes;
        }
    }

    interface Progress {
        void update(long read, long total);
    }

    static final class Transfer {
        private volatile boolean cancelled;

        void cancel() {
            // The stream checks this at each read. Its read timeout bounds a stalled connection.
            cancelled = true;
        }

        boolean isCancelled() { return cancelled; }

        void check() throws InterruptedIOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new InterruptedIOException("导入已取消");
        }
    }

    static File download(File root, Edition edition, Transfer transfer, Progress progress) throws IOException {
        HttpURLConnection connection = (HttpURLConnection) new URL(edition.filename).openConnection();
        connection.setInstanceFollowRedirects(true);
        connection.setConnectTimeout(15_000);
        connection.setReadTimeout(20_000);
        connection.setRequestProperty("Accept-Encoding", "identity");
        try {
            transfer.check();
            if (connection.getResponseCode() != HttpURLConnection.HTTP_OK) {
                throw new IOException("GitHub 下载失败，可以重试或手动导入");
            }
            try (InputStream stream = connection.getInputStream()) {
                return install(root, stream, edition, transfer, progress);
            }
        } catch (java.net.ConnectException | java.net.UnknownHostException | java.net.SocketTimeoutException
                 | javax.net.ssl.SSLException error) {
            throw new IOException("暂时连不上 GitHub，可以重试或导入已下载的发布包", error);
        } finally {
            connection.disconnect();
        }
    }

    static File importDocument(File root, ContentResolver resolver, Uri uri, Transfer transfer, Progress progress)
            throws IOException {
        try (InputStream stream = resolver.openInputStream(uri)) {
            if (stream == null) throw new IOException("无法读取文件");
            return install(root, stream, null, transfer, progress);
        }
    }

    private static File install(File root, InputStream source, Edition edition, Transfer transfer, Progress progress)
            throws IOException {
        File folder = new File(root, UUID.randomUUID().toString());
        Files.createDirectories(folder.toPath());
        boolean installed = false;
        MessageDigest digest = sha256();
        try (DigestInputStream hashed = new DigestInputStream(
                new CountedInput(source, edition == null ? 0 : edition.bytes, transfer, progress), digest);
             BufferedInputStream stream = new BufferedInputStream(hashed, 64 * 1024)) {
            stream.mark(16);
            byte[] magic = new byte[16];
            int count = 0;
            while (count < magic.length) {
                int n = stream.read(magic, count, magic.length - count);
                if (n < 0) break;
                count += n;
            }
            stream.reset();
            if (count < 16) throw new IOException("文件不完整");
            File bank = new File(folder, "bank.db");
            if (magic[0] == 'P' && magic[1] == 'K') {
                extract(stream, folder, transfer);
            } else if (edition == null && "SQLite format 3".equals(new String(magic, 0, 15,
                    java.nio.charset.StandardCharsets.US_ASCII))) {
                copy(stream, bank, MAX_DATABASE, transfer);
            } else {
                throw new IOException("请选择原版发布 ZIP 或 cet6.db");
            }
            if (edition != null) {
                byte[] buffer = new byte[64 * 1024];
                while (stream.read(buffer) != -1) transfer.check();
                if (!MessageDigest.isEqual(hex(edition.checksum), digest.digest())) {
                    throw new IOException("下载校验失败，请重试");
                }
            }
            if (!bank.isFile()) throw new IOException("压缩包中没有找到 cet6.db");
            transfer.check();
            QuestionBank.validate(bank);
            transfer.check();
            installed = true;
            return folder;
        } finally {
            if (!installed) delete(folder);
        }
    }

    private static void extract(InputStream stream, File folder, Transfer transfer) throws IOException {
        // The outer stream stays open to hash the ZIP central directory for official downloads.
        try (ZipInputStream zip = new ZipInputStream(new java.io.FilterInputStream(stream) {
            @Override public void close() {}
        })) {
            long remaining = MAX_ARCHIVE;
            int entries = 0;
            ZipEntry item;
            while ((item = zip.getNextEntry()) != null) {
                if (++entries > 20_000) throw new IOException("压缩包文件过多");
                transfer.check();
                String path = item.isDirectory() ? null : matchingPath(item.getName());
                File output = path == null ? null : new File(folder, path);
                if (output != null && output.isFile()) throw new IOException("压缩包中有重复的题库文件");
                long limit = "bank.db".equals(path) ? MAX_DATABASE : path != null ? 64 * MIB : MAX_ARCHIVE;
                remaining -= copy(zip, output, Math.min(limit, remaining), transfer);
            }
        }
    }

    private static String matchingPath(String path) {
        if (path.indexOf('\\') >= 0 || path.startsWith("/")) return null;
        String[] segments = path.split("/");
        for (String segment : segments) {
            if (".".equals(segment) || "..".equals(segment) || segment.isEmpty()) return null;
        }
        if (path.equals("cet6.db") || path.endsWith("/seed/cet6.db")) return "bank.db";
        int from = path.indexOf("resources/");
        if (from >= 0 && (from == 0 || path.charAt(from - 1) == '/')
                && path.matches("(?i).+\\.(m4a|mp3|aac|wav)")) {
            return path.substring(from);
        }
        int image = path.lastIndexOf("kaoyan-assets/");
        if (image >= 0 && path.substring(image).matches("kaoyan-assets/[a-f0-9]{64}\\.(jpg|jpeg|png|webp)")) {
            return path.substring(image);
        }
        return null;
    }

    private static long copy(InputStream input, File output, long limit, Transfer transfer) throws IOException {
        if (output != null) Files.createDirectories(output.getParentFile().toPath());
        try (FileOutputStream target = output == null ? null : new FileOutputStream(output)) {
            byte[] buffer = new byte[64 * 1024];
            long bytes = 0;
            int n;
            while ((n = input.read(buffer)) != -1) {
                transfer.check();
                bytes += n;
                if (bytes > limit) throw new IOException("文件解压后超出大小限制");
                if (target != null) target.write(buffer, 0, n);
            }
            return bytes;
        }
    }

    private static MessageDigest sha256() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException(error);
        }
    }

    private static byte[] hex(String value) {
        byte[] bytes = new byte[value.length() / 2];
        for (int i = 0; i < bytes.length; i++) {
            bytes[i] = (byte) Integer.parseInt(value.substring(i * 2, i * 2 + 2), 16);
        }
        return bytes;
    }

    static void delete(File path) {
        File[] children = path.listFiles();
        if (children != null) {
            for (File child : children) delete(child);
        }
        path.delete();
    }

    private static final class CountedInput extends java.io.FilterInputStream {
        private final long total;
        private final Transfer transfer;
        private final Progress progress;
        private long read;
        private long reported;

        CountedInput(InputStream input, long total, Transfer transfer, Progress progress) {
            super(input);
            this.total = total;
            this.transfer = transfer;
            this.progress = progress;
        }

        @Override public int read(byte[] bytes, int start, int size) throws IOException {
            transfer.check();
            int length = in.read(bytes, start, size);
            if (length > 0) {
                read += length;
                if (read > (total == 0 ? MAX_ARCHIVE : total)) throw new IOException("文件超出大小限制");
                if (read - reported >= 512 * 1024 || read == total) {
                    reported = read;
                    progress.update(read, total);
                }
            }
            return length;
        }
    }
}
