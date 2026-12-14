package com.Servicio.Orquestador.service;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class LogStreamService {

    private static final Logger log = LoggerFactory.getLogger(LogStreamService.class);
    private static final int INITIAL_TAIL_BYTES = 96 * 1024;
    private static final int MAX_CHUNK_BYTES = 64 * 1024;
    private static final Pattern SECRET_ASSIGNMENT = Pattern.compile(
            "(?i)([\\\"']?(?:password|passwd|secret|token|authorization|api[_-]?key|service[_-]?key|encryption[_-]?key|private[_-]?key|client[_-]?secret)[\\\"']?\\s*[:=]\\s*[\\\"']?)([^\\\"',\\s}]+)");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(Bearer\\s+)[A-Za-z0-9._~+/-]+=*");

    private final ProcesoService procesos;

    public LogStreamService(ProcesoService procesos) {
        this.procesos = procesos;
    }

    public LogChunk readChunk(String moduleName, long requestedOffset) {
        if (requestedOffset < 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "El cursor de logs no es valido.");
        }
        try {
            return readFrom(procesos.rutaLog(moduleName), requestedOffset, requestedOffset == 0);
        } catch (IOException exception) {
            log.warn("No se pudieron leer los logs del modulo {}", moduleName, exception);
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR,
                    "No se pudieron leer los logs del modulo.", exception);
        }
    }

    private static LogChunk readFrom(Path path, long requestedOffset, boolean initial) throws IOException {
        if (!Files.isRegularFile(path)) {
            return new LogChunk("", 0, requestedOffset > 0, false);
        }

        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            long size = channel.size();
            boolean reset = requestedOffset > size;
            if (size == 0) {
                return new LogChunk("", 0, reset, true);
            }

            long start = initial || reset ? Math.max(0, size - INITIAL_TAIL_BYTES) : requestedOffset;
            if (start > 0) {
                start = nextLineStart(channel, start, size);
            }

            long end = Math.min(size, start + MAX_CHUNK_BYTES);
            if (end <= start) {
                return new LogChunk("", start, reset, true);
            }
            end = lastCompleteLineEnd(channel, start, end);
            if (end <= start) {
                return new LogChunk("", start, reset, true);
            }

            int length = Math.toIntExact(end - start);
            ByteBuffer buffer = ByteBuffer.allocate(length);
            channel.position(start);
            while (buffer.hasRemaining() && channel.read(buffer) != -1) {
                // Read up to the captured file boundary; the writer may append concurrently.
            }
            buffer.flip();
            String content = redactSecrets(StandardCharsets.UTF_8.decode(buffer).toString());
            return new LogChunk(content, start + buffer.limit(), reset, true);
        }
    }

    private static String redactSecrets(String content) {
        return BEARER_TOKEN.matcher(SECRET_ASSIGNMENT.matcher(content)
                .replaceAll("$1[REDACTED]")).replaceAll("$1[REDACTED]");
    }

    private static long nextLineStart(FileChannel channel, long position, long size) throws IOException {
        channel.position(position);
        ByteBuffer buffer = ByteBuffer.allocate(4096);
        long cursor = position;
        while (cursor < size) {
            buffer.clear();
            buffer.limit((int) Math.min(buffer.capacity(), size - cursor));
            int count = channel.read(buffer);
            if (count < 0) {
                return size;
            }
            buffer.flip();
            for (int index = 0; index < count; index++) {
                if (buffer.get() == (byte) '\n') {
                    return cursor + index + 1;
                }
            }
            cursor += count;
        }
        return size;
    }

    private static long lastCompleteLineEnd(FileChannel channel, long start, long limit) throws IOException {
        int length = Math.toIntExact(limit - start);
        ByteBuffer buffer = ByteBuffer.allocate(length);
        channel.position(start);
        while (buffer.hasRemaining() && channel.read(buffer) != -1) {
            // Blocks are capped to limit memory used by each request.
        }
        buffer.flip();
        long lastNewlineEnd = -1;
        for (int index = 0; index < buffer.limit(); index++) {
            if (buffer.get(index) == (byte) '\n') {
                lastNewlineEnd = start + index + 1;
            }
        }
        return lastNewlineEnd;
    }

    public record LogChunk(String content, long offset, boolean reset, boolean available) { }
}
