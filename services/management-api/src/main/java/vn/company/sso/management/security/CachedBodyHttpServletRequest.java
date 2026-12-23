package vn.company.sso.management.security;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

public class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {

    public static final int DEFAULT_MAX_BYTES = 1_048_576;
    private static final int CHUNK_SIZE = 8_192;

    private final byte[] cachedBody;

    public CachedBodyHttpServletRequest(HttpServletRequest request) throws IOException {
        this(request, DEFAULT_MAX_BYTES);
    }

    public CachedBodyHttpServletRequest(HttpServletRequest request, int maxBytes) throws IOException {
        super(request);
        if (maxBytes <= 0) {
            throw new IllegalArgumentException("maxBytes must be > 0");
        }
        long declaredLength = request.getContentLengthLong();
        if (declaredLength > maxBytes) {
            throw new PayloadTooLargeException(maxBytes);
        }
        this.cachedBody = readBounded(request.getInputStream(), maxBytes);
    }

    private static byte[] readBounded(ServletInputStream inputStream, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(Math.min(maxBytes, CHUNK_SIZE));
        byte[] chunk = new byte[CHUNK_SIZE];
        int total = 0;
        int bytesRead;
        while ((bytesRead = inputStream.read(chunk)) != -1) {
            total += bytesRead;
            if (total > maxBytes) {
                throw new PayloadTooLargeException(maxBytes);
            }
            out.write(chunk, 0, bytesRead);
        }
        return out.toByteArray();
    }

    public byte[] getCachedBody() {
        return cachedBody.clone();
    }

    public static class PayloadTooLargeException extends RuntimeException {
        private final int maxBytes;

        public PayloadTooLargeException(int maxBytes) {
            super("Request body exceeds maximum allowed size of " + maxBytes + " bytes");
            this.maxBytes = maxBytes;
        }

        public int getMaxBytes() {
            return maxBytes;
        }
    }

    @Override
    public ServletInputStream getInputStream() {
        ByteArrayInputStream bais = new ByteArrayInputStream(cachedBody);
        return new ServletInputStream() {
            @Override
            public boolean isFinished() {
                return bais.available() == 0;
            }

            @Override
            public boolean isReady() {
                return true;
            }

            @Override
            public void setReadListener(ReadListener readListener) {
                throw new UnsupportedOperationException("Async read listener not supported");
            }

            @Override
            public int read() {
                return bais.read();
            }
        };
    }

    @Override
    public BufferedReader getReader() {
        return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
    }
}
