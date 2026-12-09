package uk.bl.wa.util;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.zip.GZIPOutputStream;

import org.apache.commons.io.IOUtils;
import org.junit.Test;

public class InputStreamUtilsTest {

    private static final String CONTENT = "<html><body>Hello</body></html>";
    private static final String LONG_CONTENT = longContent();

    @Test
    public void testGzipHints() throws IOException {
        for (String hint : new String[]{"gzip", "GZip", "x-gzip", "X-GZIP", " x-gzip "}) {
            assertEquals("Content-Encoding '" + hint + "' should be decompressed",
                         CONTENT, decompress(gzip(CONTENT), hint));
        }
    }

    @Test
    public void testAutoDetectGzip() throws IOException {
        assertEquals(CONTENT, decompress(gzip(CONTENT), null));
    }

    @Test
    public void testUnknownHintReturnsStreamAsIs() throws IOException {
        assertEquals(CONTENT, decompress(bytes(CONTENT), "identity"));
    }

    // Servers may claim gzip for content that is not compressed
    @Test
    public void testGzipHintOnUncompressedContent() throws IOException {
        for (String hint : new String[]{"gzip", "x-gzip", null}) {
            assertEquals("Content-Encoding '" + hint + "' on uncompressed content",
                         CONTENT, decompress(bytes(CONTENT), hint));
        }
    }

    // Truncated records are common in web archives: keep what can be decompressed
    @Test
    public void testTruncatedGzip() throws IOException {
        byte[] gz = gzip(LONG_CONTENT);
        byte[] truncated = Arrays.copyOf(gz, gz.length / 2);
        for (String hint : new String[]{"gzip", "x-gzip", null}) {
            String result = decompress(truncated, hint);
            assertFalse("Content-Encoding '" + hint + "' should give partial content", result.isEmpty());
            assertTrue("Content-Encoding '" + hint + "' should give the start of the content",
                       LONG_CONTENT.startsWith(result));
        }
    }

    // Only the GZIP trailer (CRC and size) is missing
    @Test
    public void testGzipMissingTrailer() throws IOException {
        byte[] gz = gzip(LONG_CONTENT);
        assertEquals(LONG_CONTENT, decompress(Arrays.copyOf(gz, gz.length - 8), "x-gzip"));
    }

    // Deflate does not always detect corruption at once, so garbage may follow the correct content.
    // The content before the corruption must be kept and no exception must be thrown.
    @Test
    public void testCorruptGzip() throws IOException {
        byte[] gz = gzip(LONG_CONTENT);
        for (int i = gz.length / 2; i < gz.length / 2 + 50; i++) {
            gz[i] = (byte) 0xFF;
        }
        String result = decompress(gz, "gzip");
        assertTrue("Corrupt GZIP should give the start of the content",
                   result.startsWith(LONG_CONTENT.substring(0, 1000)));
    }

    // The full chain used by WARCIndexer: the record must not fail and the hash must be calculated
    @Test
    public void testTruncatedGzipRecord() throws IOException {
        byte[] gz = gzip(LONG_CONTENT);
        byte[] truncated = Arrays.copyOf(gz, gz.length / 2);
        InputStreamUtils.HashIS hashIS = InputStreamUtils.cacheDecompressDechunkHash(
                new ByteArrayInputStream(truncated), truncated.length, "http://example.com/file.ps.gz",
                null, false, "x-gzip", null, 1024 * 1024, 10 * 1024 * 1024,
                InputStreamUtils.HASH_STAGE.first);
        String content = IOUtils.toString(hashIS.getInputStream(), StandardCharsets.UTF_8);
        assertFalse("Truncated record should give partial content", content.isEmpty());
        assertTrue(LONG_CONTENT.startsWith(content));
        assertTrue("Hash stream should be closed", hashIS.getHashStream().isClosed());
        assertTrue(hashIS.getHashStream().isHashMatched());
        assertTrue(hashIS.getHashStream().getHash().startsWith("sha1:"));
    }

    private static String decompress(byte[] data, String hint) throws IOException {
        try (InputStream in = InputStreamUtils.maybeDecompress(new ByteArrayInputStream(data), hint)) {
            return IOUtils.toString(in, StandardCharsets.UTF_8);
        }
    }

    private static byte[] bytes(String content) {
        return content.getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] gzip(String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (GZIPOutputStream gz = new GZIPOutputStream(bytes)) {
            gz.write(bytes(content));
        }
        return bytes.toByteArray();
    }

    // Varied text, so the compressed data is large enough to truncate in the middle
    private static String longContent() {
        StringBuilder sb = new StringBuilder();
        java.util.Random random = new java.util.Random(87);
        for (int i = 0; i < 5000; i++) {
            sb.append("Line ").append(i).append(": ").append(Long.toHexString(random.nextLong())).append('\n');
        }
        return sb.toString();
    }
}
