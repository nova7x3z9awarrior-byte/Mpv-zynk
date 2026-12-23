package com.nexaplay.video;

import android.net.Uri;
import androidx.annotation.NonNull;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Arrays;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.IvParameterSpec;

public final class VaultCipherDataSource {
    public interface StreamReader {
        long length();
        int readAt(long position, byte[] buffer, int offset, int length) throws IOException;
        void close() throws IOException;
    }

    public static final String SCHEME = "zynkvault";

    public static Uri buildUri(String vaultFileName) {
        return new Uri.Builder()
                .scheme(SCHEME)
                .authority("vault")
                .appendPath(vaultFileName == null ? "" : vaultFileName)
                .build();
    }

    private VaultCipherDataSource() {}

    // --- Concrete StreamReaders ---

    static final class HeaderSplitReader implements StreamReader {
        private final byte[] decryptedHeader;
        private final RandomAccessFile raf;
        private final long tailFileOffset;
        private final long logicalLength;

        HeaderSplitReader(byte[] decryptedHeader, File backingFile, long tailFileOffset, long tailLogicalLen) throws IOException {
            this.decryptedHeader = decryptedHeader;
            this.raf = new RandomAccessFile(backingFile, "r");
            this.tailFileOffset = tailFileOffset;
            this.logicalLength = decryptedHeader.length + Math.max(0L, tailLogicalLen);
        }

        @Override
        public long length() {
            return logicalLength;
        }

        @Override
        public synchronized int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
            if (position >= logicalLength) return -1;
            int totalRead = 0;
            if (position < decryptedHeader.length) {
                int hdrAvail = (int) Math.min(length, decryptedHeader.length - position);
                System.arraycopy(decryptedHeader, (int) position, buffer, offset, hdrAvail);
                totalRead += hdrAvail;
                position += hdrAvail;
                offset += hdrAvail;
                length -= hdrAvail;
            }
            if (length > 0 && position < logicalLength) {
                long filePos = tailFileOffset + (position - decryptedHeader.length);
                long maxTail = logicalLength - position;
                int want = (int) Math.min(length, maxTail);
                raf.seek(filePos);
                int n = raf.read(buffer, offset, want);
                if (n > 0) totalRead += n;
            }
            return totalRead == 0 ? -1 : totalRead;
        }

        @Override
        public void close() throws IOException {
            raf.close();
        }
    }

    static final class CtrStreamReader implements StreamReader {
        private static final long DEFAULT_DATA_OFFSET = 20L; // 4-byte "NXC1" + 16-byte IV
        private final SecretKey key;
        private final byte[] baseIv;
        private final byte[] ivBuf = new byte[16];
        private final long dataOffset;
        private final RandomAccessFile raf;
        private final long logicalLength;
        private Cipher cipher;
        private byte[] rawBuf = new byte[0];
        private byte[] plainBuf = new byte[0];

        CtrStreamReader(File file, SecretKey key, byte[] baseIv) throws IOException {
            this(file, key, baseIv, DEFAULT_DATA_OFFSET);
        }

        CtrStreamReader(File file, SecretKey key, byte[] baseIv, long dataOffset) throws IOException {
            this.key = key;
            this.baseIv = Arrays.copyOf(baseIv, 16);
            this.dataOffset = Math.max(0L, dataOffset);
            this.raf = new RandomAccessFile(file, "r");
            this.logicalLength = Math.max(0L, file.length() - this.dataOffset);
        }

        @Override
        public long length() {
            return logicalLength;
        }

        @Override
        public synchronized int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
            if (position >= logicalLength) return -1;
            int want = (int) Math.min(length, logicalLength - position);
            long blockIndex = position / 16L;
            int blockOffset = (int) (position % 16L);

            long alignedFileOffset = dataOffset + (blockIndex * 16L);
            int alignedReadLen = blockOffset + want;
            if (rawBuf.length < alignedReadLen) {
                rawBuf = new byte[Math.max(alignedReadLen, 65536)];
            }
            raf.seek(alignedFileOffset);
            int got = 0;
            while (got < alignedReadLen) {
                int n = raf.read(rawBuf, got, alignedReadLen - got);
                if (n < 0) break;
                got += n;
            }
            if (got <= blockOffset) return -1;

            try {
                fillBlockCounter(baseIv, blockIndex, ivBuf);
                if (cipher == null) {
                    cipher = Cipher.getInstance("AES/CTR/NoPadding");
                }
                cipher.init(Cipher.DECRYPT_MODE, key, new IvParameterSpec(ivBuf));
                if (plainBuf.length < got) {
                    plainBuf = new byte[Math.max(got, 65536)];
                }
                int plainLen = cipher.doFinal(rawBuf, 0, got, plainBuf, 0);
                int copyLen = Math.min(want, plainLen - blockOffset);
                if (copyLen <= 0) return -1;
                System.arraycopy(plainBuf, blockOffset, buffer, offset, copyLen);
                return copyLen;
            } catch (Exception e) {
                cipher = null;
                throw new IOException("AES-CTR decrypt failed", e);
            }
        }

        private static void fillBlockCounter(byte[] baseIv, long blockOffset, byte[] outIv) {
            System.arraycopy(baseIv, 0, outIv, 0, 16);
            long carry = blockOffset;
            for (int i = 15; i >= 0 && carry > 0L; i--) {
                long sum = (outIv[i] & 0xFFL) + (carry & 0xFFL);
                outIv[i] = (byte) (sum & 0xFFL);
                carry = (carry >>> 8) + (sum >>> 8);
            }
        }

        @Override
        public void close() throws IOException {
            raf.close();
            cipher = null;
            rawBuf = new byte[0];
            plainBuf = new byte[0];
        }
    }

    static final class ChunkedGcmReader implements StreamReader {
        private static final class ChunkMeta {
            final long logicalStart;
            final long fileEncStart;
            final int encLen;
            final int plainLen;
            final byte[] iv;

            ChunkMeta(long logicalStart, long fileEncStart, int encLen, int plainLen, byte[] iv) {
                this.logicalStart = logicalStart;
                this.fileEncStart = fileEncStart;
                this.encLen = encLen;
                this.plainLen = plainLen;
                this.iv = iv;
            }
        }

        private final RandomAccessFile raf;
        private final SecretKey key;
        private final ArrayList<ChunkMeta> chunks = new ArrayList<>();
        private final long totalLength;
        private int cachedChunkIdx = -1;
        private byte[] cachedPlain = null;

        ChunkedGcmReader(File file, SecretKey key) throws IOException {
            this.key = key;
            long logicalPos = 0L;
            try (DataInputStream dis = new DataInputStream(new FileInputStream(file))) {
                byte[] magic = new byte[4];
                dis.readFully(magic);
                long filePos = 4L;
                long fileLen = file.length();
                while (filePos < fileLen) {
                    int ivLen = dis.readUnsignedByte();
                    byte[] iv = new byte[ivLen];
                    dis.readFully(iv);
                    int encLen = dis.readInt();
                    long encStart = filePos + 1L + ivLen + 4L;
                    long skipped = 0L;
                    while (skipped < encLen) {
                        long s = dis.skip(encLen - skipped);
                        if (s <= 0) throw new EOFException("Truncated V3 vault chunk");
                        skipped += s;
                    }
                    // AES-GCM 128-bit tag = 16 bytes
                    int plainLen = Math.max(0, encLen - 16);
                    chunks.add(new ChunkMeta(logicalPos, encStart, encLen, plainLen, iv));
                    logicalPos += plainLen;
                    filePos = encStart + encLen;
                }
            }
            this.totalLength = logicalPos;
            this.raf = new RandomAccessFile(file, "r");
        }

        @Override
        public long length() {
            return totalLength;
        }

        @Override
        public synchronized int readAt(long position, byte[] buffer, int offset, int length) throws IOException {
            if (position >= totalLength || chunks.isEmpty()) return -1;
            int idx = findChunkIndex(position);
            if (idx < 0) return -1;
            int totalRead = 0;
            while (length > 0 && idx < chunks.size()) {
                ChunkMeta meta = chunks.get(idx);
                byte[] plain = getDecryptedChunk(idx, meta);
                int inChunkOff = (int) (position - meta.logicalStart);
                if (inChunkOff < 0 || inChunkOff >= plain.length) break;
                int copyLen = Math.min(length, plain.length - inChunkOff);
                System.arraycopy(plain, inChunkOff, buffer, offset, copyLen);
                totalRead += copyLen;
                position += copyLen;
                offset += copyLen;
                length -= copyLen;
                idx++;
            }
            return totalRead == 0 ? -1 : totalRead;
        }

        private int findChunkIndex(long position) {
            int lo = 0, hi = chunks.size() - 1;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                ChunkMeta m = chunks.get(mid);
                if (position < m.logicalStart) hi = mid - 1;
                else if (position >= m.logicalStart + m.plainLen) lo = mid + 1;
                else return mid;
            }
            return -1;
        }

        private byte[] getDecryptedChunk(int idx, ChunkMeta meta) throws IOException {
            if (idx == cachedChunkIdx && cachedPlain != null) return cachedPlain;
            byte[] enc = new byte[meta.encLen];
            raf.seek(meta.fileEncStart);
            raf.readFully(enc);
            try {
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, meta.iv));
                byte[] dec = c.doFinal(enc);
                cachedChunkIdx = idx;
                cachedPlain = dec;
                return dec;
            } catch (Exception e) {
                throw new IOException("V3 GCM decrypt failed", e);
            }
        }

        @Override
        public void close() throws IOException {
            raf.close();
            cachedPlain = null;
        }
    }

    public static InputStream toInputStream(final StreamReader reader) {
        return new InputStream() {
            private long pos = 0L;
            private final byte[] single = new byte[1];

            @Override
            public int read() throws IOException {
                int n = read(single, 0, 1);
                return n < 0 ? -1 : (single[0] & 0xFF);
            }

            @Override
            public int read(@NonNull byte[] b, int off, int len) throws IOException {
                if (pos >= reader.length()) return -1;
                int n = reader.readAt(pos, b, off, len);
                if (n > 0) pos += n;
                return n;
            }

            @Override
            public void close() throws IOException {
                reader.close();
            }
        };
    }

    public static byte[] readAllBytesForTest(StreamReader reader) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        long pos = 0L;
        while (pos < reader.length()) {
            int n = reader.readAt(pos, buf, 0, buf.length);
            if (n <= 0) break;
            bos.write(buf, 0, n);
            pos += n;
        }
        return bos.toByteArray();
    }
}
