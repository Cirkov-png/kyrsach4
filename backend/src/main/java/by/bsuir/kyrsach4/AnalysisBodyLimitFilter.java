package by.bsuir.kyrsach4;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.ObjectMapper;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.ByteArrayInputStream;
import java.io.IOException;

/** These mutations contain identifiers/options only, never archive data. */
@Component
@Order(10)
class AnalysisBodyLimitFilter extends OncePerRequestFilter {
    private static final int LIMIT = 8192;
    private final ObjectMapper strict =
            new ObjectMapper(
                    JsonFactory.builder()
                            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
                            .build());

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI().substring(request.getContextPath().length());
        return !(request.getMethod().equals("POST") && path.equals("/api/analyses"))
                && !(request.getMethod().equals("DELETE") && path.equals("/api/me"));
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (request.getContentLengthLong() > LIMIT) {
            reject(response, 413, "Размер запроса превышает 8 КиБ");
            return;
        }
        byte[] body = request.getInputStream().readNBytes(LIMIT + 1);
        if (body.length > LIMIT) {
            reject(response, 413, "Размер запроса превышает 8 КиБ");
            return;
        }
        try {
            var parser = strict.createParser(body);
            try (parser) {
                if (strict.readTree(parser) == null || parser.nextToken() != null)
                    throw new IOException("Invalid JSON");
            }
        } catch (IOException ex) {
            reject(response, 400, "Некорректный JSON запроса");
            return;
        }
        chain.doFilter(
                new HttpServletRequestWrapper(request) {
                    @Override
                    public ServletInputStream getInputStream() {
                        ByteArrayInputStream bytes = new ByteArrayInputStream(body);
                        return new ServletInputStream() {
                            public int read() {
                                return bytes.read();
                            }

                            public int read(byte[] b, int off, int len) {
                                return bytes.read(b, off, len);
                            }

                            public boolean isFinished() {
                                return bytes.available() == 0;
                            }

                            public boolean isReady() {
                                return true;
                            }

                            public void setReadListener(ReadListener listener) {
                                throw new UnsupportedOperationException("Synchronous JSON body");
                            }
                        };
                    }
                },
                response);
    }

    private static void reject(HttpServletResponse response, int status, String message)
            throws IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.setCharacterEncoding("UTF-8");
        response.getWriter().write("{\"detail\":\"" + message + "\"}");
    }
}
